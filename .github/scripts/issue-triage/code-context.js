// Finds the few source files that an issue or a review comment is probably about, and applies
// the edits a model proposes to exactly those files.
//
// The search is deliberately plain: significant words from the text are matched against the
// sources, and a file that shares more of them ranks higher. It is a hint for the model, not a
// diagnosis, and the fix scripts only write to files this module returned.
//
// Code files come before resource files, and locale variants (res/values-*) are skipped: a report
// almost never means one of those, and they used to fill the whole context of a feature request
// while the code that would have to change never reached the model.
const fs = require('node:fs');
const path = require('node:path');

const ROOTS = [
  'manager/src/main',
  'common/src/main',
  'server/src/main',
  'starter/src/main',
  'shell/src/main',
  'stub/src/main',
  'api/api/src/main',
  'api/shared/src/main',
  'api/provider/src/main',
  'api/server-shared/src/main',
];

const EXTENSIONS = new Set(['.kt', '.java', '.xml']);
const SKIP_DIRS = new Set(['build', 'test', 'androidTest', 'out', 'demo', 'example']);
const MAX_SCAN_BYTES = 256 * 1024;
const MAX_TERMS = 80;
const MAX_CHANGES = 10;

// Words that appear in so many reports and sources that matching one says nothing about which
// file is meant.
const STOPWORDS = new Set([
  'after', 'again', 'against', 'already', 'android', 'another', 'because', 'before', 'being',
  'cannot', 'could', 'does', 'doesnt', 'doing', 'error', 'even', 'every', 'from', 'have',
  'having', 'issue', 'just', 'like', 'manager', 'maybe', 'more', 'most', 'much', 'must',
  'need', 'only', 'other', 'please', 'problem', 'same', 'should', 'shizuku', 'some', 'still',
  'such', 'than', 'that', 'their', 'there', 'these', 'they', 'this', 'those', 'through',
  'time', 'under', 'using', 'version', 'want', 'were', 'what', 'when', 'where', 'which',
  'while', 'will', 'with', 'without', 'would', 'your',
]);

function normalizePath(value) {
  return String(value || '').replace(/\\/g, '/').replace(/^\.\//, '').trim();
}

function isResource(rel) {
  return rel.includes('/res/');
}

function isTranslationDir(name) {
  return name.startsWith('values-');
}

function escapeRegExp(value) {
  return value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function keywords(text) {
  const terms = new Set();
  for (const word of String(text || '').toLowerCase().split(/[^a-z0-9]+/)) {
    if (word.length < 4 || STOPWORDS.has(word)) continue;
    terms.add(word);
    if (terms.size >= MAX_TERMS) break;
  }
  return [...terms];
}

function walk(root, relative, files) {
  let entries;
  try {
    entries = fs.readdirSync(path.join(root, relative), { withFileTypes: true });
  } catch {
    return;
  }

  for (const entry of entries) {
    if (entry.name.startsWith('.')) continue;
    const rel = `${relative}/${entry.name}`;
    if (entry.isDirectory()) {
      if (!SKIP_DIRS.has(entry.name) && !isTranslationDir(entry.name)) walk(root, rel, files);
      continue;
    }
    if (entry.isFile() && EXTENSIONS.has(path.extname(entry.name))) files.push(rel);
  }
}

/**
 * Returns the matching files with their contents, capped so the request stays small.
 * extraPaths are always considered first, which is how a review comment points at the file it
 * was written on.
 */
function collectCodeContext({
  root,
  text,
  extraPaths = [],
  maxFiles = 6,
  maxFileChars = 12000,
  maxTotalChars = 48000,
}) {
  const files = [];
  for (const dir of ROOTS) walk(root, dir, files);

  const terms = keywords(text);
  const pattern = terms.length > 0 ? new RegExp(terms.map(escapeRegExp).join('|'), 'gi') : null;
  const extra = new Set(extraPaths.map(normalizePath).filter(Boolean));
  const scored = [];

  for (const rel of files) {
    const full = path.join(root, rel);
    let stat;
    try {
      stat = fs.statSync(full);
    } catch {
      continue;
    }
    if (!stat.isFile() || stat.size > MAX_SCAN_BYTES) continue;

    const content = fs.readFileSync(full, 'utf8');
    const matches = pattern ? content.match(pattern) || [] : [];
    const distinct = new Set(matches.map((match) => match.toLowerCase()));
    let score = distinct.size * 100 + Math.min(matches.length, 50);
    if (extra.has(rel)) score += 100000;
    if (score > 0) scored.push({ path: rel, content, score });
  }

  // A file that was pointed at explicitly stays first, then code before resources, then the
  // score. Ties go by path so the same issue produces the same context every run.
  scored.sort(
    (a, b) =>
      Number(extra.has(b.path)) - Number(extra.has(a.path)) ||
      Number(isResource(a.path)) - Number(isResource(b.path)) ||
      b.score - a.score ||
      a.path.localeCompare(b.path)
  );

  const selected = scored.slice(0, maxFiles);
  const context = [];
  let remaining = maxTotalChars;
  for (const file of selected) {
    if (remaining < 1000) break;
    const take = Math.min(maxFileChars, remaining, file.content.length);
    context.push({
      path: file.path,
      content: file.content.slice(0, take),
      truncated: take < file.content.length,
    });
    remaining -= take;
  }

  return { files: context, paths: context.map((file) => file.path) };
}

/**
 * Applies find/replace edits to the files that were read. The text to find must occur exactly
 * once, so a repeated snippet is refused instead of replaced in the wrong place. If any edit
 * fails, every file is put back and the reason is thrown.
 */
function applyChanges({ root, changes, allowedPaths }) {
  if (!Array.isArray(changes) || changes.length === 0) throw new Error('No changes were proposed');
  if (changes.length > MAX_CHANGES) throw new Error(`Too many changes: ${changes.length}`);

  const allowed = new Set(allowedPaths.map(normalizePath));
  const originals = new Map();

  try {
    for (const change of changes) {
      const rel = normalizePath(change.path);
      if (!allowed.has(rel)) {
        throw new Error(`Refusing to change ${rel || '(no path)'}: it is not one of the files that were read`);
      }
      if (path.isAbsolute(rel) || rel.split('/').includes('..')) {
        throw new Error(`Refusing to change ${rel}: the path is outside the repository`);
      }

      const file = path.join(root, rel);
      if (!originals.has(file)) originals.set(file, fs.readFileSync(file, 'utf8'));
      const content = fs.readFileSync(file, 'utf8');

      if (typeof change.find !== 'string' || change.find.length < 3) {
        throw new Error(`${rel}: the text to replace is missing or too short`);
      }
      if (typeof change.replace !== 'string') {
        throw new Error(`${rel}: the replacement is missing`);
      }

      const parts = content.split(change.find);
      if (parts.length !== 2) {
        throw new Error(`${rel}: the text to replace occurs ${parts.length - 1} times`);
      }
      fs.writeFileSync(file, parts[0] + change.replace + parts[1], 'utf8');
    }
  } catch (error) {
    for (const [file, content] of originals) fs.writeFileSync(file, content, 'utf8');
    throw error;
  }

  return [...new Set(changes.map((change) => normalizePath(change.path)))];
}

module.exports = { ROOTS, applyChanges, collectCodeContext, keywords, normalizePath };
