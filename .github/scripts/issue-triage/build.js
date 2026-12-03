// Builds the manager, the module almost every fix touches. A change is only proposed when this
// passes, so an automated pull request starts from something that compiles. It is not a test of
// the behaviour: that still needs a device.
//
// lintDebug is listed first because it fails on a call to an API newer than minSdk, which is a crash
// the compiler does not catch, and that failure should be read before the build runs.
const BUILD_ARGS = ['--console=plain', ':manager:lintDebug', ':manager:assembleDebug'];
const MAX_BUFFER = 32 * 1024 * 1024;

async function buildManager({ exec, root, core }) {
  core.info('Linting and building :manager:lintDebug and :manager:assembleDebug');
  const result = await exec.getExecOutput('./gradlew', BUILD_ARGS, {
    cwd: root,
    ignoreReturnCode: true,
    maxBuffer: MAX_BUFFER,
  });
  core.info(`Gradle exited with ${result.exitCode}`);
  return result;
}

/**
 * The lines of a failed build that are worth showing, without the progress noise.
 */
function buildTail(result, maxChars = 2500) {
  const text = `${result.stdout || ''}\n${result.stderr || ''}`.replace(/\u001b\[[0-9;]*m/g, '');
  const lines = text.split('\n');
  const errors = lines.filter((line) =>
    /^e: |^FAILURE:|^> Task .* FAILED|error:|What went wrong/i.test(line)
  );
  const useful = (errors.length > 0 ? errors : lines).map((line) => line.trimEnd()).filter(Boolean);
  return useful.slice(-25).join('\n').slice(-maxChars);
}

module.exports = { buildManager, buildTail };
