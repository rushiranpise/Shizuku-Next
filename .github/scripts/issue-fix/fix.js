// Manual issue fix: a maintainer picks an issue, the model proposes edits in the files that a
// keyword search matched, the build is the gate, and a draft pull request is opened. Nothing is
// merged automatically, and nothing is pushed when the build fails.
//
// The issue text is written by anyone, so it is only ever data in the prompt: the reply is
// checked, the paths are limited to the files that were read, and every edit must replace a
// snippet that occurs exactly once.
const { buildProviders, askProviders } = require('../issue-triage/providers');
const { applyChanges, collectCodeContext } = require('../issue-triage/code-context');
const { buildManager, buildTail } = require('../issue-triage/build');
const { buildPatchMessages, parsePatch } = require('../issue-triage/patch');

const MARKER = '<!-- issue-fix -->';
const MAX_TOKENS = 8000;
const REQUEST_TIMEOUT_MS = 180 * 1000;

/**
 * Turns model text into something safe for a markdown comment or a pull request title.
 */
function clean(text, maxChars = 300) {
  return String(text || '')
    .replace(/[\r\n]+/g, ' ')
    .replace(/[<>]/g, '')
    .slice(0, maxChars)
    .trim();
}

function htmlEscape(text) {
  return String(text).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function runUrl(context) {
  return `${context.serverUrl}/${context.repo.owner}/${context.repo.repo}/actions/runs/${context.runId}`;
}

function buildFailureComment({ tail, model, url }) {
  return [
    MARKER,
    '### Automated fix did not build',
    '',
    'The change proposed for this issue did not compile, so nothing was pushed.',
    '',
    '<details><summary>Build output</summary>',
    '',
    `<pre>${htmlEscape(tail)}</pre>`,
    '',
    '</details>',
    '',
    `Model: ${model}`,
    `Run: ${url}`,
  ].join('\n');
}

function noChangeComment({ reason, model, url }) {
  return [
    MARKER,
    '### No automated fix',
    '',
    'The model could not find a safe change in the files it read, so nothing was pushed.',
    ...(reason ? ['', `Reason: ${clean(reason, 600)}`] : []),
    '',
    `Model: ${model}`,
    `Run: ${url}`,
  ].join('\n');
}

function applyFailureComment({ reason, model, url }) {
  return [
    MARKER,
    '### Automated fix was not applied',
    '',
    'The change the model proposed did not match the sources exactly, so nothing was pushed. ' +
      'This usually happens when a snippet occurs more than once or was shortened.',
    ...(reason ? ['', `Reason: ${clean(reason, 600)}`] : []),
    '',
    `Model: ${model}`,
    `Run: ${url}`,
  ].join('\n');
}

function pullRequestBody({ issueNumber, summary, model, files, url }) {
  return [
    `Closes #${issueNumber}`,
    '',
    summary || 'Automated change for the linked issue.',
    '',
    `Model: ${model}`,
    `Files: ${files.map((file) => `\`${file}\``).join(', ')}`,
    '',
    'The change comes from a keyword search over the sources and is only checked by compiling, ' +
      'not on a device. Review before merging.',
    '',
    `Run: ${url}`,
  ].join('\n');
}

async function run({ github, context, core, exec, fetchImpl, retryDelayMs, root }) {
  const { owner, repo } = context.repo;
  const issueNumber = Number(context.payload.inputs?.issue_number);
  if (!Number.isInteger(issueNumber) || issueNumber <= 0) throw new Error('No valid issue number');

  const workspace = root || process.env.GITHUB_WORKSPACE || process.cwd();
  const dryRun =
    context.payload.inputs?.dry_run === true || String(context.payload.inputs?.dry_run) === 'true';
  const url = runUrl(context);

  const providers = buildProviders();
  if (providers.length === 0) {
    core.setFailed('Neither HMS_API_KEY nor OPENROUTER_API_KEY is set, so no fix can be proposed');
    return;
  }

  const { data: issue } = await github.rest.issues.get({ owner, repo, issue_number: issueNumber });
  if (issue.pull_request) throw new Error(`#${issueNumber} is a pull request, not an issue`);

  const report = `${issue.title}\n\n${issue.body || ''}`;
  const code = collectCodeContext({
    root: workspace,
    text: report,
    maxFiles: 8,
    maxFileChars: 16000,
    maxTotalChars: 64000,
  });

  const comment = (body) =>
    github.rest.issues.createComment({ owner, repo, issue_number: issueNumber, body });

  if (code.files.length === 0) {
    await comment(
      [
        MARKER,
        '### No automated fix',
        '',
        'No source file matched this report, so nothing was changed.',
        '',
        `Run: ${url}`,
      ].join('\n')
    );
    core.info('No source file matched the report');
    return;
  }

  const { value: patch, model } = await askProviders({
    providers,
    messages: buildPatchMessages({
      subject: { kind: 'issue', title: issue.title, body: issue.body || '' },
      files: code.files,
    }),
    core,
    fetchImpl,
    retryDelayMs,
    maxTokens: MAX_TOKENS,
    timeoutMs: REQUEST_TIMEOUT_MS,
    parse: parsePatch,
  });

  if (patch.changes.length === 0) {
    await comment(noChangeComment({ reason: patch.reason, model, url }));
    core.info('The model proposed no changes');
    return;
  }

  let changed;
  try {
    changed = applyChanges({ root: workspace, changes: patch.changes, allowedPaths: code.paths });
  } catch (error) {
    await comment(applyFailureComment({ reason: error.message, model, url }));
    core.setFailed(`The proposed change was not applied: ${error.message}`);
    return;
  }

  const status = await exec.getExecOutput('git', ['status', '--porcelain'], {
    cwd: workspace,
    ignoreReturnCode: true,
  });
  if (status.stdout.trim() === '') {
    await comment(noChangeComment({ reason: 'The proposed edits left the files unchanged', model, url }));
    core.info('The edits left the files unchanged');
    return;
  }

  const build = await buildManager({ exec, root: workspace, core });
  if (build.exitCode !== 0) {
    await comment(buildFailureComment({ tail: buildTail(build), model, url }));
    core.setFailed('The proposed fix did not build');
    return;
  }

  if (dryRun) {
    core.info(`Dry run: ${changed.join(', ')} changed and built, nothing pushed`);
    await core.summary
      .addHeading('Issue fix dry run', 3)
      .addList([`Issue: #${issueNumber}`, `Model: ${model}`, `Files: ${changed.join(', ')}`])
      .write();
    return;
  }

  const branch = `ai/fix-${issueNumber}-${context.runId}`;
  try {
    await exec.exec('git', ['config', 'user.name', 'github-actions[bot]'], { cwd: workspace });
    await exec.exec('git', ['config', 'user.email', '41898282+github-actions[bot]@users.noreply.github.com'], {
      cwd: workspace,
    });
    await exec.exec('git', ['checkout', '-b', branch], { cwd: workspace });
    await exec.exec('git', ['add', '-A'], { cwd: workspace });
    await exec.exec('git', ['commit', '-m', `fix: apply suggested fix for #${issueNumber}`], {
      cwd: workspace,
    });
    await exec.exec('git', ['push', 'origin', `HEAD:refs/heads/${branch}`], { cwd: workspace });
  } catch (error) {
    await comment(
      [
        MARKER,
        '### Automated fix was not pushed',
        '',
        `The build passed, but the branch could not be pushed: ${clean(error.message, 300)}`,
        '',
        `Run: ${url}`,
      ].join('\n')
    );
    core.setFailed(`The branch was not pushed: ${error.message}`);
    return;
  }

  const { data: repoInfo } = await github.rest.repos.get({ owner, repo });
  const { data: pr } = await github.rest.pulls.create({
    owner,
    repo,
    title: clean(issue.title, 200) || `Fix #${issueNumber}`,
    head: branch,
    base: repoInfo.default_branch,
    draft: true,
    body: pullRequestBody({ issueNumber, summary: patch.summary, model, files: changed, url }),
  });

  await comment(
    [MARKER, `A draft pull request with an automated fix is up: #${pr.number}.`].join('\n')
  );
  core.info(`Opened draft #${pr.number} from ${branch}`);
}

module.exports = run;
Object.assign(module.exports, {
  MARKER,
  applyFailureComment,
  buildFailureComment,
  clean,
  noChangeComment,
  pullRequestBody,
});
