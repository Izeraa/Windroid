import express from 'express';
import JSZip from 'jszip';
import { execFile } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);
const app = express();
const PORT = Number(process.env.PORT || 3000);
const ROOT_DIR = process.cwd();
const PROJECT_ROOT = path.resolve(ROOT_DIR, 'winedroid-project');

interface ProjectFileEntry {
  path: string;
  size: number;
  binary: boolean;
  status: 'modified' | 'added' | 'unchanged';
  insertions: number;
  deletions: number;
}

const BINARY_EXTS = new Set(['.png', '.jpg', '.jpeg', '.webp', '.ico', '.jar', '.apk']);

function walkProjectFiles(dir: string, base: string): string[] {
  const results: string[] = [];
  if (!fs.existsSync(dir)) return results;
  const entries = fs.readdirSync(dir, { withFileTypes: true });
  for (const entry of entries) {
    if (entry.name === '.git' || entry.name === 'build' || entry.name === '.gradle') continue;
    const full = path.join(dir, entry.name);
    const rel = base ? `${base}/${entry.name}` : entry.name;
    if (entry.isDirectory()) {
      results.push(...walkProjectFiles(full, rel));
    } else if (entry.isFile()) {
      results.push(rel);
    }
  }
  return results.sort((a, b) => a.localeCompare(b));
}

async function getGitDiffMap(): Promise<Map<string, { status: 'modified' | 'added'; insertions: number; deletions: number }>> {
  const map = new Map<string, { status: 'modified' | 'added'; insertions: number; deletions: number }>();
  if (!fs.existsSync(path.join(PROJECT_ROOT, '.git'))) return map;

  try {
    const { stdout: statusOut } = await execFileAsync('git', ['-C', PROJECT_ROOT, 'status', '--porcelain']);
    for (const line of statusOut.split('\n')) {
      if (!line.trim()) continue;
      const code = line.slice(0, 2);
      const filePath = line.slice(3).trim();
      if (!filePath) continue;
      const isAdded = code.includes('A') || code.includes('?');
      map.set(filePath, {
        status: isAdded ? 'added' : 'modified',
        insertions: 0,
        deletions: 0,
      });
    }

    const { stdout: numstatOut } = await execFileAsync('git', ['-C', PROJECT_ROOT, 'diff', '--numstat']);
    for (const line of numstatOut.split('\n')) {
      if (!line.trim()) continue;
      const parts = line.split('\t');
      if (parts.length < 3) continue;
      const ins = Number.parseInt(parts[0], 10) || 0;
      const del = Number.parseInt(parts[1], 10) || 0;
      const filePath = parts[2].trim();
      const existing = map.get(filePath);
      map.set(filePath, {
        status: existing?.status ?? 'modified',
        insertions: ins,
        deletions: del,
      });
    }
  } catch {
    // Git metadata optional if running outside git checkout
  }

  return map;
}

app.get('/api/project/summary', async (_req, res) => {
  try {
    if (!fs.existsSync(PROJECT_ROOT)) {
      res.status(404).json({ error: 'WineDroid project directory not found' });
      return;
    }

    const relFiles = walkProjectFiles(PROJECT_ROOT, '');
    const diffMap = await getGitDiffMap();

    let commitHash = '4e048e9';
    let branch = 'main';
    try {
      const { stdout: hashOut } = await execFileAsync('git', ['-C', PROJECT_ROOT, 'rev-parse', '--short', 'HEAD']);
      commitHash = hashOut.trim() || commitHash;
      const { stdout: branchOut } = await execFileAsync('git', ['-C', PROJECT_ROOT, 'rev-parse', '--abbrev-ref', 'HEAD']);
      branch = branchOut.trim() || branch;
    } catch {
      // ignore
    }

    let totalInsertions = 0;
    let totalDeletions = 0;
    let modifiedCount = 0;
    let addedCount = 0;

    const files: ProjectFileEntry[] = relFiles.map((rel) => {
      const full = path.join(PROJECT_ROOT, rel);
      const stat = fs.statSync(full);
      const ext = path.extname(rel).toLowerCase();
      const diff = diffMap.get(rel);
      const status = diff?.status ?? 'unchanged';
      const insertions = diff?.insertions ?? 0;
      const deletions = diff?.deletions ?? 0;
      if (status === 'modified') modifiedCount++;
      if (status === 'added') addedCount++;
      totalInsertions += insertions;
      totalDeletions += deletions;

      return {
        path: rel,
        size: stat.size,
        binary: BINARY_EXTS.has(ext),
        status,
        insertions,
        deletions,
      };
    });

    res.json({
      repoUrl: 'https://github.com/Izeraa/WineDroid',
      branch,
      commitHash,
      totalFiles: files.length,
      modifiedCount,
      addedCount,
      totalInsertions,
      totalDeletions,
      files,
    });
  } catch (err) {
    res.status(500).json({ error: err instanceof Error ? err.message : 'Failed to inspect project' });
  }
});

app.get('/api/project/file', async (req, res) => {
  const rawPath = typeof req.query.path === 'string' ? req.query.path : '';
  if (!rawPath) {
    res.status(400).json({ error: 'Missing path query parameter' });
    return;
  }

  const normalized = path.normalize(rawPath).replace(/^([/\\])+/, '');
  const resolved = path.resolve(PROJECT_ROOT, normalized);
  if (!resolved.startsWith(PROJECT_ROOT + path.sep) || !fs.existsSync(resolved)) {
    res.status(404).json({ error: 'File not found' });
    return;
  }

  const stat = fs.statSync(resolved);
  if (!stat.isFile()) {
    res.status(400).json({ error: 'Target is not a file' });
    return;
  }

  const ext = path.extname(resolved).toLowerCase();
  const isBinary = BINARY_EXTS.has(ext);
  const content = isBinary ? '' : fs.readFileSync(resolved, 'utf8');

  let diff = '';
  if (!isBinary && fs.existsSync(path.join(PROJECT_ROOT, '.git'))) {
    try {
      const { stdout } = await execFileAsync('git', ['-C', PROJECT_ROOT, 'diff', '--', normalized]);
      diff = stdout;
    } catch {
      diff = '';
    }
  }

  res.json({
    path: normalized.replace(/\\/g, '/'),
    size: stat.size,
    binary: isBinary,
    content,
    diff,
  });
});

app.get('/api/project/download-patch', async (_req, res) => {
  try {
    const staticPatch = path.resolve(ROOT_DIR, 'dist', 'winedroid-fixes.patch');
    if (fs.existsSync(path.join(PROJECT_ROOT, '.git'))) {
      const { stdout } = await execFileAsync('git', ['-C', PROJECT_ROOT, 'diff'], {
        maxBuffer: 10 * 1024 * 1024,
      });
      res.setHeader('Content-Type', 'text/x-patch; charset=utf-8');
      res.setHeader('Content-Disposition', 'attachment; filename="winedroid-fixes.patch"');
      res.send(stdout);
      return;
    }
    if (fs.existsSync(staticPatch)) {
      res.setHeader('Content-Type', 'text/x-patch; charset=utf-8');
      res.setHeader('Content-Disposition', 'attachment; filename="winedroid-fixes.patch"');
      res.send(fs.readFileSync(staticPatch, 'utf8'));
      return;
    }
    res.status(404).json({ error: 'Patch file unavailable' });
  } catch (err) {
    res.status(500).json({ error: err instanceof Error ? err.message : 'Failed to generate patch' });
  }
});

app.get('/api/project/download-zip', async (_req, res) => {
  try {
    if (fs.existsSync(PROJECT_ROOT)) {
      const zip = new JSZip();
      const relFiles = walkProjectFiles(PROJECT_ROOT, '');
      for (const rel of relFiles) {
        const full = path.join(PROJECT_ROOT, rel);
        const data = fs.readFileSync(full);
        const isExec = rel.endsWith('.sh') || rel === 'gradlew';
        zip.file(rel, data, isExec ? { unixPermissions: '755' } : undefined);
      }
      const buffer = await zip.generateAsync({
        type: 'nodebuffer',
        compression: 'DEFLATE',
        compressionOptions: { level: 6 },
      });
      res.setHeader('Content-Type', 'application/zip');
      res.setHeader('Content-Length', String(buffer.length));
      res.setHeader('Content-Disposition', 'attachment; filename="WineDroid-fixed.zip"');
      res.setHeader('Cache-Control', 'no-store');
      res.send(buffer);
      return;
    }

    const staticZip = path.resolve(ROOT_DIR, 'dist', 'WineDroid-fixed.zip');
    if (fs.existsSync(staticZip)) {
      const buffer = fs.readFileSync(staticZip);
      res.setHeader('Content-Type', 'application/zip');
      res.setHeader('Content-Length', String(buffer.length));
      res.setHeader('Content-Disposition', 'attachment; filename="WineDroid-fixed.zip"');
      res.send(buffer);
      return;
    }

    res.status(404).json({ error: 'WineDroid archive unavailable' });
  } catch (err) {
    res.status(500).json({ error: err instanceof Error ? err.message : 'Failed to build zip archive' });
  }
});

async function startServer() {
  if (process.env.NODE_ENV !== 'production') {
    const { createServer: createViteServer } = await import('vite');
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distDir = path.resolve(ROOT_DIR, 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`WineDroid Studio server listening on http://0.0.0.0:${PORT}`);
  });
}

startServer();
