#!/usr/bin/env node
'use strict';

const fs = require('fs');
const path = require('path');

function fail(msg) {
  process.stderr.write('Error: ' + msg + '\n');
  process.exit(1);
}

const inputPath = process.argv[2];
const outputPath = process.argv[3];

if (!inputPath || !outputPath) {
  fail('Usage: node ua-tour-analyze.js <input.json> <output.json>');
}

let data;
try {
  data = JSON.parse(fs.readFileSync(inputPath, 'utf8'));
} catch (e) {
  fail('Failed to read/parse input JSON: ' + e.message);
}

const nodes = Array.isArray(data.nodes) ? data.nodes : [];
const edges = Array.isArray(data.edges) ? data.edges : [];
const layers = Array.isArray(data.layers) ? data.layers : [];

const nodeById = new Map();
for (const n of nodes) nodeById.set(n.id, n);

// ---- Fan-in / Fan-out ----
const fanIn = new Map();
const fanOut = new Map();
for (const n of nodes) {
  fanIn.set(n.id, 0);
  fanOut.set(n.id, 0);
}
for (const e of edges) {
  if (fanOut.has(e.source)) fanOut.set(e.source, fanOut.get(e.source) + 1);
  if (fanIn.has(e.target)) fanIn.set(e.target, fanIn.get(e.target) + 1);
}

const fanInRanking = [...fanIn.entries()]
  .map(([id, count]) => ({ id, fanIn: count, name: nodeById.get(id) ? nodeById.get(id).name : id }))
  .sort((a, b) => b.fanIn - a.fanIn)
  .slice(0, 20);

const fanOutRanking = [...fanOut.entries()]
  .map(([id, count]) => ({ id, fanOut: count, name: nodeById.get(id) ? nodeById.get(id).name : id }))
  .sort((a, b) => b.fanOut - a.fanOut)
  .slice(0, 20);

// ---- Entry point candidates ----
const ENTRY_FILENAMES = new Set([
  'index.ts', 'index.js', 'main.ts', 'main.js', 'app.ts', 'app.js', 'server.ts', 'server.js',
  'mod.rs', 'main.go', 'main.py', 'main.rs', 'manage.py', 'app.py', 'wsgi.py', 'asgi.py',
  'run.py', '__main__.py', 'Application.java', 'Main.java', 'Program.cs', 'config.ru',
  'index.php', 'App.swift', 'Application.kt', 'main.cpp', 'main.c',
]);

const fanOutValues = [...fanOut.values()].sort((a, b) => a - b);
const fanInValues = [...fanIn.values()].sort((a, b) => a - b);

function percentileThreshold(sortedArr, percentileFromTop) {
  if (sortedArr.length === 0) return 0;
  const idx = Math.max(0, Math.floor(sortedArr.length * (1 - percentileFromTop)));
  return sortedArr[idx];
}

const top10PctFanOutThreshold = percentileThreshold(fanOutValues, 0.10);
const bottom25PctFanInThreshold = sortedBottomThreshold(fanInValues, 0.25);

function sortedBottomThreshold(sortedArr, percentileFromBottom) {
  if (sortedArr.length === 0) return 0;
  const idx = Math.min(sortedArr.length - 1, Math.floor(sortedArr.length * percentileFromBottom));
  return sortedArr[idx];
}

function pathDepth(filePath) {
  if (!filePath) return 99;
  const normalized = filePath.replace(/^\.\//, '');
  return normalized.split('/').length - 1; // 0 = root, 1 = one level deep
}

const entryScores = [];
for (const n of nodes) {
  let score = 0;
  const fp = n.filePath || '';
  const baseName = n.name || path.basename(fp);

  if (n.type === 'document') {
    const depth = pathDepth(fp);
    if (baseName === 'README.md' && depth === 0) {
      score += 5;
    } else if (/\.md$/i.test(baseName) && depth === 0) {
      score += 2;
    }
  } else if (n.type === 'file' || n.type === 'config') {
    if (ENTRY_FILENAMES.has(baseName)) score += 3;
    const depth = pathDepth(fp);
    if (depth <= 1) score += 1;
    if ((fanOut.get(n.id) || 0) >= top10PctFanOutThreshold && top10PctFanOutThreshold > 0) score += 1;
    if ((fanIn.get(n.id) || 0) <= bottom25PctFanInThreshold) score += 1;
  }

  if (score > 0) {
    entryScores.push({ id: n.id, score, name: n.name, summary: n.summary || '' });
  }
}

entryScores.sort((a, b) => b.score - a.score);
const entryPointCandidates = entryScores.slice(0, 5);

// ---- BFS from top code entry point (skip documentation nodes) ----
const topCodeEntry = entryScores.find((c) => {
  const n = nodeById.get(c.id);
  return n && n.type !== 'document';
});

const bfsTraversal = { startNode: null, order: [], depthMap: {}, byDepth: {} };

if (topCodeEntry) {
  const startId = topCodeEntry.id;
  bfsTraversal.startNode = startId;

  const adjacency = new Map();
  for (const e of edges) {
    if (e.type === 'imports' || e.type === 'calls') {
      if (!adjacency.has(e.source)) adjacency.set(e.source, []);
      adjacency.get(e.source).push(e.target);
    }
  }

  const visited = new Set([startId]);
  const queue = [{ id: startId, depth: 0 }];
  const order = [];
  const depthMap = {};

  while (queue.length > 0) {
    const { id, depth } = queue.shift();
    order.push(id);
    depthMap[id] = depth;
    const neighbors = adjacency.get(id) || [];
    for (const next of neighbors) {
      if (!visited.has(next)) {
        visited.add(next);
        queue.push({ id: next, depth: depth + 1 });
      }
    }
  }

  bfsTraversal.order = order;
  bfsTraversal.depthMap = depthMap;
  const byDepth = {};
  for (const [id, depth] of Object.entries(depthMap)) {
    if (!byDepth[depth]) byDepth[depth] = [];
    byDepth[depth].push(id);
  }
  bfsTraversal.byDepth = byDepth;
}

// ---- Non-code file inventory ----
const nonCodeFiles = {
  documentation: [],
  infrastructure: [],
  data: [],
  config: [],
};

for (const n of nodes) {
  const entry = { id: n.id, name: n.name, summary: n.summary || '' };
  if (n.type === 'document') {
    nonCodeFiles.documentation.push(entry);
  } else if (n.type === 'service' || n.type === 'pipeline' || n.type === 'resource') {
    nonCodeFiles.infrastructure.push({ ...entry, type: n.type });
  } else if (n.type === 'table' || n.type === 'schema' || n.type === 'endpoint') {
    nonCodeFiles.data.push({ ...entry, type: n.type });
  } else if (n.type === 'config') {
    nonCodeFiles.config.push(entry);
  }
}

// ---- Tightly coupled clusters ----
const edgeKeySet = new Set();
const edgeTypesBidir = new Set(['imports', 'calls']);
for (const e of edges) {
  if (edgeTypesBidir.has(e.type)) {
    edgeKeySet.add(e.source + '->' + e.target + '::' + e.type);
  }
}

function hasBidirectional(a, b) {
  for (const t of edgeTypesBidir) {
    if (edgeKeySet.has(a + '->' + b + '::' + t) && edgeKeySet.has(b + '->' + a + '::' + t)) {
      return true;
    }
  }
  return false;
}

const pairEdgeCount = new Map();
for (const e of edges) {
  const key = [e.source, e.target].sort().join('|');
  pairEdgeCount.set(key, (pairEdgeCount.get(key) || 0) + 1);
}

const clusterSeeds = [];
const nodeIds = nodes.map((n) => n.id);
for (let i = 0; i < nodeIds.length; i++) {
  for (let j = i + 1; j < nodeIds.length; j++) {
    if (hasBidirectional(nodeIds[i], nodeIds[j])) {
      clusterSeeds.push([nodeIds[i], nodeIds[j]]);
    }
  }
}

// Expand seeds by adding nodes connected to 2+ existing members
const clusters = [];
const usedSeeds = new Set();
for (const seed of clusterSeeds) {
  const seedKey = seed.slice().sort().join('|');
  if (usedSeeds.has(seedKey)) continue;
  usedSeeds.add(seedKey);

  const clusterSet = new Set(seed);
  let changed = true;
  while (changed && clusterSet.size < 5) {
    changed = false;
    for (const n of nodeIds) {
      if (clusterSet.has(n)) continue;
      let connections = 0;
      for (const member of clusterSet) {
        const key = [n, member].sort().join('|');
        if (pairEdgeCount.has(key)) connections++;
      }
      if (connections >= 2) {
        clusterSet.add(n);
        changed = true;
        if (clusterSet.size >= 5) break;
      }
    }
  }

  const clusterNodes = [...clusterSet];
  let edgeCount = 0;
  for (const e of edges) {
    if (clusterSet.has(e.source) && clusterSet.has(e.target)) edgeCount++;
  }
  clusters.push({ nodes: clusterNodes, edgeCount });
}

// Dedup clusters with identical node sets, sort by edgeCount desc
const seenClusterKeys = new Set();
const dedupedClusters = [];
for (const c of clusters.sort((a, b) => b.edgeCount - a.edgeCount)) {
  const key = c.nodes.slice().sort().join('|');
  if (seenClusterKeys.has(key)) continue;
  seenClusterKeys.add(key);
  dedupedClusters.push(c);
}
const topClusters = dedupedClusters.slice(0, 10);

// ---- Layers ----
const layersOut = {
  count: layers.length,
  list: layers.map((l) => ({ id: l.id, name: l.name, description: l.description })),
};

// ---- Node summary index ----
const nodeSummaryIndex = {};
for (const n of nodes) {
  nodeSummaryIndex[n.id] = { name: n.name, type: n.type, summary: n.summary || '' };
}

const result = {
  scriptCompleted: true,
  entryPointCandidates,
  fanInRanking,
  fanOutRanking,
  bfsTraversal,
  nonCodeFiles,
  clusters: topClusters,
  layers: layersOut,
  nodeSummaryIndex,
  totalNodes: nodes.length,
  totalEdges: edges.length,
};

try {
  fs.writeFileSync(outputPath, JSON.stringify(result, null, 2));
} catch (e) {
  fail('Failed to write output JSON: ' + e.message);
}

process.exit(0);
