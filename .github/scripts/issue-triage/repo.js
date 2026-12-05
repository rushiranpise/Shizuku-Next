// Read-only access to the checked-out sources for the triage model.
//
// The issue and the few files a keyword search ranked highest are not the whole repository: it is
// several megabytes, and a prompt cannot carry it. This module lets the model ask for what the
// first ranking missed: search for a symbol, read a file (or a line range of a large one), and
// list a directory. Every path is checked against the repository roots, and every reply is capped
// so one run cannot grow without bound.
const fs = require('node:fs');
const path = require('node:path');
const { ROOTS, normalizePath } = require('./code-context');

const EXTENSIONS = new Set(['.kt', '.java', '.xml']);
const SKIP_DIRS = new Set(['build', 'test', 'androidTest', 'out', 'demo', 'example']);

const MAX_SEARCH_RESULTS = 25;
const MAX_SEARCH_LINE = 240;
const MAX_READ_CHARS = 80 * 1000;
const MAX_TOOL_OUTPUT_CHARS = 200 * 1000;
const MAX_GUIDE_CHARS = 6000;
const MAX_LIST_ENTRIES = 200;

function isTranslationDir(name) {
  return name.startsWith('values-');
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
 * The path as it may be read, or null. Only the source roots, source extensions and paths inside
 * the repository are allowed.
 */
function safePath(value) {
  const rel = normalizePath(value);
  if (!rel || path.isAbsolute(rel) || rel.split('/').includes('..')) return null;
  if (!EXTENSIONS.has(path.extname(rel))) return null;
  if (!ROOTS.some((root) => rel === root || rel.startsWith(`${root}/`))) return null;
  return rel;
}

/**
 * Builds the file index once, then answers search, read and ls requests from it. The content of
 * every file that is touched is cached, because a model commonly searches and then reads the same
 * files. A request never throws: an unusable one comes back as an error the model can correct.
 */
function createRepo({ root }) {
  const files = [];
  for (const dir of ROOTS) walk(root, dir, files);
  files.sort();

  const contents = new Map();
  const readPaths = new Set();
  let outputChars = 0;

  const readContent = (rel) => {
    if (!contents.has(rel)) {
      try {
        contents.set(rel, fs.readFileSync(path.join(root, rel), 'utf8'));
      } catch {
        contents.set(rel, null);
      }
    }
    return contents.get(rel);
  };

  const search = (query) => {
    const needle = String(query || '').trim();
    if (needle.length < 3) return { error: 'The query must be at least 3 characters.' };
    if (needle.length > 200) return { error: 'The query is too long; use a symbol or a short phrase.' };

    const lower = needle.toLowerCase();
    const matches = [];
    let total = 0;
    for (const rel of files) {
      const content = readContent(rel);
      if (!content || !content.toLowerCase().includes(lower)) continue;
      const lines = content.split('\n');
      for (let i = 0; i < lines.length; i++) {
        if (!lines[i].toLowerCase().includes(lower)) continue;
        total += 1;
        if (matches.length < MAX_SEARCH_RESULTS) {
          matches.push({ path: rel, line: i + 1, text: lines[i].trim().slice(0, MAX_SEARCH_LINE) });
        }
      }
    }

    return {
      query: needle,
      total,
      matches,
      ...(total > matches.length ? { truncated: true } : {}),
    };
  };

  const read = ({ path: requested, start_line: startLine, end_line: endLine }) => {
    const rel = safePath(requested);
    if (!rel) {
      return { error: `Refusing to read ${requested}: it is not a source file under the repository roots.` };
    }
    const content = readContent(rel);
    if (content === null) return { error: `Could not read ${rel}.` };

    const lines = content.split('\n');
    const from = Math.max(1, Math.min(Number(startLine) || 1, lines.length));
    const to = Math.max(from, Math.min(Number(endLine) || lines.length, lines.length));
    let text = lines.slice(from - 1, to).join('\n');
    const truncated = text.length > MAX_READ_CHARS || to < lines.length;
    if (text.length > MAX_READ_CHARS) text = text.slice(0, MAX_READ_CHARS);

    readPaths.add(rel);
    return {
      path: rel,
      from_line: from,
      to_line: to,
      total_lines: lines.length,
      content: text,
      ...(truncated ? { truncated: true } : {}),
    };
  };

  const ls = ({ path: requested }) => {
    const dir = normalizePath(requested);
    if (!dir || path.isAbsolute(dir) || dir.split('/').includes('..')) {
      return { error: `Refusing to list ${requested}.` };
    }

    const prefix = `${dir.replace(/\/$/, '')}/`;
    const entries = new Map();
    for (const file of files) {
      if (!file.startsWith(prefix)) continue;
      const rest = file.slice(prefix.length);
      const slash = rest.indexOf('/');
      if (slash === -1) entries.set(rest, 'file');
      else entries.set(rest.slice(0, slash), 'directory');
    }

    return {
      path: dir,
      entries: [...entries]
        .slice(0, MAX_LIST_ENTRIES)
        .map(([name, kind]) => ({ name, kind })),
      ...(entries.size > MAX_LIST_ENTRIES ? { truncated: true } : {}),
    };
  };

  const guide = () => {
    const modules = ROOTS.map((dir) => ({
      dir,
      count: files.filter((file) => file.startsWith(`${dir}/`)).length,
    })).filter((module) => module.count > 0);

    const managerPrefix = 'manager/src/main/java/moe/shizuku/manager/';
    const packages = new Map();
    for (const file of files) {
      if (!file.startsWith(managerPrefix)) continue;
      const rest = file.slice(managerPrefix.length);
      const slash = rest.indexOf('/');
      if (slash === -1) continue;
      const name = rest.slice(0, slash);
      packages.set(name, (packages.get(name) || 0) + 1);
    }

    const lines = [
      'Repository: Shizuku Next, an Android app in Kotlin with some Java and XML.',
      'The code field holds only the files a keyword search ranked highest. Use search, read and ls for the rest.',
      '',
      'Modules:',
      ...modules.map((module) => `- ${module.dir} (${module.count} files)`),
      '',
      'manager/src/main/java/moe/shizuku/manager packages:',
      ...[...packages]
        .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
        .slice(0, 40)
        .map(([name, count]) => `- ${name}/ (${count})`),
    ];

    return lines.join('\n').slice(0, MAX_GUIDE_CHARS);
  };

  const run = (request) => {
    if (!request || typeof request !== 'object') {
      return { error: 'The tool request must be an object.' };
    }

    let result;
    switch (request.tool) {
      case 'search':
        result = search(request.query);
        break;
      case 'read':
        result = read(request);
        break;
      case 'ls':
        result = ls(request);
        break;
      default:
        return { error: `Unknown tool ${JSON.stringify(request.tool)}. Use search, read or ls.` };
    }

    const size = JSON.stringify(result).length;
    if (outputChars + size > MAX_TOOL_OUTPUT_CHARS) {
      return { error: 'The tool output limit for this run is reached. Answer with what you have.' };
    }
    outputChars += size;
    return result;
  };

  return {
    files,
    guide,
    run,
    readPaths: () => [...readPaths],
  };
}

module.exports = { createRepo, safePath };
