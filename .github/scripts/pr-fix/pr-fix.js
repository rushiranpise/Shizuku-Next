// Addresses a comment on a pull request that asks for a change: CodeRabbit's inline findings and a
// maintainer's review or conversation comment. CodeRabbit's summaries are ignored, and the
// workflow also filters out acknowledgements such as "thanks".
//
// Only branches in this repository are changed. The workflow token cannot push to a fork, so a
// pull request from one is left alone. The fix is pushed to the pull request's own branch, which
// updates the pull request, and is only attempted when the manager builds.
//
// The comment is written by anyone, so it is only ever data in the prompt; edits are limited to
// the files that were read and must replace a snippet that occurs exactly once.
const { buildProviders, askProviders } = require('../issue-triage/providers');
const { applyChanges, collectCodeContext, normalizePath } = require('../issue-triage/code-context');
const { buildManager, buildTail } = require('../issue-triage/build');
const { buildPatchMessages, parsePatch } = require('../issue-triage/patch');

const MARKER = '<!-- ai-pr-fix -->';
const MAX_TOKENS = 8000;
const REQUEST_TIMEOUT_MS = 180 * 1000;

// CodeRabbit reviews every push, so a loop is possible. After this many automated fixes on one
// pull request, only a maintainer comment starts another one.
const MAX_BOT_COMMITS = 3;
const BOT_COMMIT_SUBJECT = 'fix: address review findings';

const MAINTAINER_ASSOCIATIONS = new Set(['OWNER', 'MEMBER', 'COLLABORATOR']);

function truncate(text, maxChars) {
  const value = String(text || '');
  return value.length > maxChars ? `${value.slice(0, maxChars)}\n[truncated]` : value;
}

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

async function reply({ github, owner, repo, pullNumber, comment, body }) {
  // An inline review comment has a thread to answer in; a conversation comment is answered on
  // the pull request itself.
  if (comment.path) {
    await github.rest.pulls.createReplyForReviewComment({
      owner,
      repo,
      pull_number: pullNumber,
      comment_id: comment.id,
      body,
    });
    return;
  }
  await github.rest.issues.createComment({ owner, repo, issue_number: pullNumber, body });
}

async function run({ github, context, core, exec, fetchImpl, retryDelayMs, root }) {
  const { owner, repo } = context.repo;
  const comment = context.payload.comment;
  const pullNumber = Number(
    context.payload.pull_request?.number ?? context.payload.issue?.number
  );
  if (!comment || !Number.isInteger(pullNumber) || pullNumber <= 0) {
    throw new Error('No pull request comment in the event');
  }

  const workspace = root || process.env.GITHUB_WORKSPACE || process.cwd();
  const url = runUrl(context);
  const isMaintainer = MAINTAINER_ASSOCIATIONS.has(comment.author_association);
  const fromCodeRabbit = comment.user?.login === 'coderabbitai[bot]';

  // The workflow already ignores CodeRabbit summaries; this keeps the script from spending a
  // request and a build on one if it is ever run directly.
  if (fromCodeRabbit && !comment.path) {
    core.info('A CodeRabbit summary is not a fix request, nothing to do');
    return;
  }

  const { data: pr } = await github.rest.pulls.get({ owner, repo, pull_number: pullNumber });
  if (pr.state !== 'open') {
    core.info(`#${pullNumber} is ${pr.state}, nothing to do`);
    return;
  }
  if (pr.head.repo?.full_name !== `${owner}/${repo}`) {
    core.info(`#${pullNumber} comes from a fork, which the workflow token cannot push to`);
    return;
  }

  if (fromCodeRabbit) {
    const commits = await github.paginate(github.rest.pulls.listCommits, {
      owner,
      repo,
      pull_number: pullNumber,
      per_page: 100,
    });
    const automated = commits.filter((commit) =>
      (commit.commit?.message || '').startsWith(BOT_COMMIT_SUBJECT)
    ).length;
    if (automated >= MAX_BOT_COMMITS) {
      core.info(`#${pullNumber} already has ${automated} automated fixes, stopping here`);
      return;
    }
  }

  const providers = buildProviders();
  if (providers.length === 0) {
    core.warning('Neither HMS_API_KEY nor OPENROUTER_API_KEY is set, so no fix can be proposed');
    if (isMaintainer) {
      await reply({
        github,
        owner,
        repo,
        pullNumber,
        comment,
        body: `${MARKER}\nThe automated fix is not set up: neither HMS_API_KEY nor OPENROUTER_API_KEY is set.`,
      });
    }
    return;
  }

  // The changed files are the likeliest place for a review finding, and an inline comment names
  // its own file. Both are passed first so the keyword search cannot crowd them out.
  const changed = await github.paginate(github.rest.pulls.listFiles, {
    owner,
    repo,
    pull_number: pullNumber,
    per_page: 100,
  });
  const extraPaths = [];
  if (comment.path) extraPaths.push(comment.path);
  for (const file of changed) {
    if (extraPaths.length >= 6) break;
    if (!extraPaths.includes(file.filename)) extraPaths.push(file.filename);
  }

  const code = collectCodeContext({
    root: workspace,
    text: `${pr.title}\n${comment.body || ''}`,
    extraPaths,
    maxFiles: 6,
    maxFileChars: 20000,
    maxTotalChars: 60000,
  });

  // A review comment on a file outside the scanned sources, such as a build script or a
  // test, has no context to fix it from.
  const commentPath = comment.path ? normalizePath(comment.path) : null;
  if (commentPath && !code.paths.includes(commentPath)) {
    core.info(`${commentPath} is outside the sources this workflow changes`);
    if (isMaintainer) {
      await reply({
        github,
        owner,
        repo,
        pullNumber,
        comment,
        body: `${MARKER}\nThis comment is on ${clean(commentPath, 200)}, which the automated fix does not change.`,
      });
    }
    return;
  }

  if (code.files.length === 0) {
    core.info('No source file matched the comment');
    if (isMaintainer) {
      await reply({
        github,
        owner,
        repo,
        pullNumber,
        comment,
        body: `${MARKER}\nNo source file matched this comment, so nothing was changed.`,
      });
    }
    return;
  }

  const { value: patch, model } = await askProviders({
    providers,
    messages: buildPatchMessages({
      subject: {
        kind: 'review_comment',
        path: comment.path || null,
        comment: truncate(comment.body, 8000),
        pull_request: { title: pr.title, body: truncate(pr.body, 3000) },
      },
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
    core.info('The model proposed no changes');
    if (isMaintainer) {
      await reply({
        github,
        owner,
        repo,
        pullNumber,
        comment,
        body: [
          MARKER,
          'No code change was identified for this comment, so nothing was pushed.',
          ...(patch.reason ? ['', `Reason: ${clean(patch.reason, 600)}`] : []),
          '',
          `Model: ${model}`,
        ].join('\n'),
      });
    }
    return;
  }

  let changedPaths;
  try {
    changedPaths = applyChanges({
      root: workspace,
      changes: patch.changes,
      allowedPaths: code.paths,
    });
  } catch (error) {
    core.setFailed(`The proposed change was not applied: ${error.message}`);
    await reply({
      github,
      owner,
      repo,
      pullNumber,
      comment,
      body: [
        MARKER,
        'The automated change did not match the sources exactly, so nothing was pushed.',
        '',
        `Reason: ${clean(error.message, 500)}`,
        `Run: ${url}`,
      ].join('\n'),
    });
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
    await reply({
      github,
      owner,
      repo,
      pullNumber,
      comment,
      body: [
        MARKER,
        '### Automated fix did not build',
        '',
        'The change proposed for this comment did not compile, so nothing was pushed.',
        '',
        '<details><summary>Build output</summary>',
        '',
        `<pre>${htmlEscape(buildTail(build))}</pre>`,
        '',
        '</details>',
        '',
        `Model: ${model}`,
        `Run: ${url}`,
      ].join('\n'),
    });
    core.setFailed('The proposed fix did not build');
    return;
  }

  const branch = pr.head.ref;
  try {
    await exec.exec('git', ['config', 'user.name', 'github-actions[bot]'], { cwd: workspace });
    await exec.exec('git', ['config', 'user.email', '41898282+github-actions[bot]@users.noreply.github.com'], {
      cwd: workspace,
    });
    await exec.exec('git', ['checkout', '-B', branch], { cwd: workspace });
    await exec.exec('git', ['add', '-A'], { cwd: workspace });
    await exec.exec(
      'git',
      [
        'commit',
        '-m',
        BOT_COMMIT_SUBJECT,
        '-m',
        `Automated change for ${comment.html_url || `#${pullNumber}`}.`,
      ],
      { cwd: workspace }
    );
    await exec.exec('git', ['push', 'origin', `HEAD:refs/heads/${branch}`], { cwd: workspace });
  } catch (error) {
    await reply({
      github,
      owner,
      repo,
      pullNumber,
      comment,
      body: [
        MARKER,
        'The change compiled, but it could not be pushed to this branch.',
        '',
        `Reason: ${clean(error.message, 300)}`,
        `Run: ${url}`,
      ].join('\n'),
    });
    core.setFailed(`The branch was not pushed: ${error.message}`);
    return;
  }

  const sha = (await exec.getExecOutput('git', ['rev-parse', '--short', 'HEAD'], { cwd: workspace }))
    .stdout.trim();

  await reply({
    github,
    owner,
    repo,
    pullNumber,
    comment,
    body: [
      MARKER,
      `Addressed in ${sha}: ${clean(patch.summary, 300) || 'automated change'}`,
      '',
      `Model: ${model}`,
    ].join('\n'),
  });
  core.info(`Pushed ${sha} to ${branch}: ${changedPaths.join(', ')}`);
}

module.exports = run;
Object.assign(module.exports, { MAX_BOT_COMMITS, MARKER, MAINTAINER_ASSOCIATIONS, clean });
