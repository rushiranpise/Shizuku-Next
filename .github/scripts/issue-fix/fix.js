// Issue fix, started by the triage for an issue that stays open, or by a maintainer. The model
// can search and read the checked-out sources and proposes edits in the files it read, the build
// is the gate, and a pull request is opened ready for review. Nothing is merged automatically,
// and nothing is pushed when the build fails. CodeRabbit skips drafts by default, so the pull
// request is not one; its findings on it are addressed by the pull request fix.
//
// The issue text is written by anyone, so it is only ever data in the prompt: the reply is
// checked, the paths are limited to the files that were read, and every edit must replace a
// snippet that occurs exactly once.
const { buildProviders, askProviders } = require('../issue-triage/providers');
const { applyChanges, collectCodeContext } = require('../issue-triage/code-context');
const { buildManager, buildTail } = require('../issue-triage/build');
const { MAX_TOOL_CALLS, buildPatchMessages, parsePatch } = require('../issue-triage/patch');
const { createRepo } = require('../issue-triage/repo');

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

function buildFailureComment({ tail }) {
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
  ].join('\n');
}

function applyFailureComment({ reason }) {
  return [
    MARKER,
    '### Automated fix was not applied',
    '',
    'The change the model proposed did not match the sources exactly, so nothing was pushed. ' +
      'This usually happens when a snippet occurs more than once or was shortened.',
    ...(reason ? ['', `Reason: ${clean(reason, 600)}`] : []),
  ].join('\n');
}

function pullRequestBody({ issueNumber, summary, files }) {
  return [
    `Closes #${issueNumber}`,
    '',
    summary || 'Automated change for the linked issue.',
    '',
    `Files: ${files.map((file) => `\`${file}\``).join(', ')}`,
    '',
    'The change comes from a keyword search over the sources and is only checked by compiling, ' +
      'not on a device. Review before merging.',
  ].join('\n');
}

async function run({ github, context, core, exec, fetchImpl, retryDelayMs, root }) {
  const { owner, repo } = context.repo;
  const issueNumber = Number(context.payload.inputs?.issue_number);
  if (!Number.isInteger(issueNumber) || issueNumber <= 0) throw new Error('No valid issue number');

  const workspace = root || process.env.GITHUB_WORKSPACE || process.cwd();
  const dryRun =
    context.payload.inputs?.dry_run === true || String(context.payload.inputs?.dry_run) === 'true';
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

  // The model can search and read the whole source tree. The ranked files stay in the first
  // message as a starting point, so a model that does not use the tools is no worse off.
  let repoReader = null;
  try {
    repoReader = createRepo({ root: workspace });
  } catch (error) {
    core.warning(`Could not index the sources: ${error.message}`);
  }

  const comment = (body) =>
    github.rest.issues.createComment({ owner, repo, issue_number: issueNumber, body });

  if (code.files.length === 0 && !repoReader) {
    core.info('No source file matched the report and the sources could not be read');
    return;
  }

  const subject = { kind: 'issue', title: issue.title, body: issue.body || '' };
  const messages = buildPatchMessages({
    subject,
    files: code.files,
    repoGuide: repoReader ? repoReader.guide() : '',
    tools: Boolean(repoReader),
  });

  let patch;
  let toolPatch = false;
  try {
    ({ value: patch } = await askProviders({
      providers,
      messages,
      core,
      fetchImpl,
      retryDelayMs,
      maxTokens: MAX_TOKENS,
      timeoutMs: REQUEST_TIMEOUT_MS,
      tool: repoReader ? repoReader.run : undefined,
      maxToolCalls: MAX_TOOL_CALLS,
      parse: parsePatch,
    }));
    toolPatch = Boolean(repoReader);
  } catch (error) {
    // A model that cannot follow the tool protocol still gets the old single-shot prompt.
    core.warning(`The repository tools did not produce a patch: ${error.message}`);
    ({ value: patch } = await askProviders({
      providers,
      messages: buildPatchMessages({ subject, files: code.files }),
      core,
      fetchImpl,
      retryDelayMs,
      maxTokens: MAX_TOKENS,
      timeoutMs: REQUEST_TIMEOUT_MS,
      parse: parsePatch,
    }));
  }

  if (patch.changes.length === 0) {
    core.info('The model proposed no changes');
    return;
  }

  // A file the model read through the tool may be changed too; a fallback patch did not see those
  // reads, so it may only change the ranked files.
  const allowedPaths = [
    ...new Set([
      ...code.paths,
      ...(toolPatch && repoReader ? repoReader.readPaths() : []),
    ]),
  ];

  let changed;
  try {
    changed = applyChanges({ root: workspace, changes: patch.changes, allowedPaths });
  } catch (error) {
    await comment(applyFailureComment({ reason: error.message }));
    core.setFailed(`The proposed change was not applied: ${error.message}`);
    return;
  }

  const status = await exec.getExecOutput('git', ['status', '--porcelain'], {
    cwd: workspace,
    ignoreReturnCode: true,
  });
  if (status.stdout.trim() === '') {
    core.info('The edits left the files unchanged');
    return;
  }

  const build = await buildManager({ exec, root: workspace, core });
  if (build.exitCode !== 0) {
    await comment(buildFailureComment({ tail: buildTail(build) }));
    core.setFailed('The proposed fix did not build');
    return;
  }

  if (dryRun) {
    core.info(`Dry run: ${changed.join(', ')} changed and built, nothing pushed`);
    await core.summary
      .addHeading('Issue fix dry run', 3)
      .addList([`Issue: #${issueNumber}`, `Files: ${changed.join(', ')}`])
      .write();
    return;
  }

  // The triage rewrites the title, so its prefix says what the change is.
  const type = /^feat(?:\(|:)/i.test(issue.title) ? 'feat' : 'fix';
  const files = changed.map((file) => `\`${file}\``).join(', ');
  const findings = await comment(
    [
      MARKER,
      '### Automated fix',
      '',
      patch.summary || 'Automated change for this report.',
      '',
      `Files: ${files}`,
      '',
      'Opening a pull request for review.',
    ].join('\n')
  );

  const branch = `ai/fix-${issueNumber}-${context.runId}`;
  try {
    await exec.exec('git', ['config', 'user.name', 'github-actions[bot]'], { cwd: workspace });
    await exec.exec('git', ['config', 'user.email', '41898282+github-actions[bot]@users.noreply.github.com'], {
      cwd: workspace,
    });
    await exec.exec('git', ['checkout', '-b', branch], { cwd: workspace });
    await exec.exec('git', ['add', '-A'], { cwd: workspace });
    await exec.exec('git', ['commit', '-m', `${type}: apply the automated change for #${issueNumber}`], {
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
    // CodeRabbit skips draft pull requests by default, and its findings are what starts the
    // pull request fix, so this one opens ready for review.
    draft: false,
    body: pullRequestBody({ issueNumber, summary: patch.summary, files: changed }),
  });

  await github.rest.issues.updateComment({
    owner,
    repo,
    comment_id: findings.data.id,
    body: [
      MARKER,
      '### Automated fix',
      '',
      patch.summary || 'Automated change for this report.',
      '',
      `Files: ${files}`,
      '',
      `Pull request: #${pr.number}`,
    ].join('\n'),
  });
  core.info(`Opened #${pr.number} from ${branch}`);
}

module.exports = run;
Object.assign(module.exports, {
  MARKER,
  applyFailureComment,
  buildFailureComment,
  clean,
  pullRequestBody,
});
