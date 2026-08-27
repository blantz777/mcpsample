#!/usr/bin/env node
'use strict';

const fs = require('fs');
const path = require('path');

function fail(msg) {
  console.error('ERROR: ' + msg);
  process.exit(1);
}

const inputPath = process.argv[2];
const outputPath = process.argv[3];
if (!inputPath || !outputPath) {
  fail('Usage: node ua-arch-analyze.js <input.json> <output.json>');
}

let data;
try {
  data = JSON.parse(fs.readFileSync(inputPath, 'utf8'));
} catch (e) {
  fail('Failed to read/parse input: ' + e.message);
}

const fileNodes = data.fileNodes || [];
const importEdges = data.importEdges || [];
const allEdges = data.allEdges || [];

if (fileNodes.length === 0) {
  fail('No fileNodes provided');
}

// ---------- A. Directory Grouping ----------
function dirOf(fp) {
  const idx = fp.lastIndexOf('/');
  return idx === -1 ? '' : fp.substring(0, idx);
}

const filePaths = fileNodes.map((n) => n.filePath || n.name || '');

function commonPrefix(paths) {
  if (paths.length === 0) return '';
  const split = paths.map((p) => p.split('/'));
  const minLen = Math.min(...split.map((s) => s.length));
  const prefixParts = [];
  for (let i = 0; i < minLen - 1; i++) {
    const seg = split[0][i];
    if (split.every((s) => s[i] === seg)) {
      prefixParts.push(seg);
    } else {
      break;
    }
  }
  return prefixParts.length ? prefixParts.join('/') + '/' : '';
}

const prefix = commonPrefix(filePaths);

function groupNameFor(node) {
  const fp = node.filePath || node.name || '';
  let rest = fp;
  if (prefix && rest.startsWith(prefix)) {
    rest = rest.substring(prefix.length);
  }
  const parts = rest.split('/').filter(Boolean);
  if (parts.length > 1) {
    return parts[0];
  } else if (parts.length === 1) {
    // flat file directly under prefix (or root) - group by extension pattern
    const fname = parts[0];
    if (/\.test\.|\.spec\.|^test_|_test\.go$|Test\.java$|_spec\.rb$|Test\.php$|Tests\.cs$/.test(fname)) {
      return 'test';
    }
    if (/\.config\.|config/i.test(fname) && node.type === 'config') {
      return 'config';
    }
    // group flat files by extension
    const extMatch = fname.match(/\.([a-zA-Z0-9]+)$/);
    const ext = extMatch ? extMatch[1] : 'noext';
    return '_root_' + ext;
  }
  return '_root_';
}

const directoryGroups = {};
const groupNameById = {};
for (const node of fileNodes) {
  const g = groupNameFor(node);
  groupNameById[node.id] = g;
  if (!directoryGroups[g]) directoryGroups[g] = [];
  directoryGroups[g].push(node.id);
}

// ---------- B. Node Type Grouping ----------
const nodeTypeGroups = {};
for (const node of fileNodes) {
  const t = node.type || 'unknown';
  if (!nodeTypeGroups[t]) nodeTypeGroups[t] = [];
  nodeTypeGroups[t].push(node.id);
}

// ---------- C. Import Adjacency Matrix ----------
const fileFanOut = {};
const fileFanIn = {};
const importAdj = {}; // id -> Set of imported ids

for (const node of fileNodes) {
  fileFanOut[node.id] = 0;
  fileFanIn[node.id] = 0;
}

for (const edge of importEdges) {
  if (!importAdj[edge.source]) importAdj[edge.source] = new Set();
  importAdj[edge.source].add(edge.target);
  if (fileFanOut[edge.source] !== undefined) fileFanOut[edge.source]++;
  if (fileFanIn[edge.target] !== undefined) fileFanIn[edge.target]++;
}

const groupImportsFrom = {}; // group -> Set(groups it imports from)
const groupImportedBy = {}; // group -> Set(groups that import it)

for (const edge of importEdges) {
  const gSrc = groupNameById[edge.source];
  const gTgt = groupNameById[edge.target];
  if (gSrc === undefined || gTgt === undefined) continue;
  if (!groupImportsFrom[gSrc]) groupImportsFrom[gSrc] = new Set();
  groupImportsFrom[gSrc].add(gTgt);
  if (!groupImportedBy[gTgt]) groupImportedBy[gTgt] = new Set();
  groupImportedBy[gTgt].add(gSrc);
}

// ---------- D. Cross-Category Dependency Analysis ----------
const nodeTypeById = {};
for (const node of fileNodes) nodeTypeById[node.id] = node.type;

const crossCategoryMap = {}; // key: fromType|toType|edgeType -> count
for (const edge of allEdges) {
  const fromType = nodeTypeById[edge.source];
  const toType = nodeTypeById[edge.target];
  if (fromType === undefined || toType === undefined) continue;
  if (fromType === toType) continue; // cross-category only means different node types here per spec examples; but same-type edges handled elsewhere. Keep separate.
  const key = fromType + '|' + toType + '|' + edge.type;
  crossCategoryMap[key] = (crossCategoryMap[key] || 0) + 1;
}
const crossCategoryEdges = Object.entries(crossCategoryMap).map(([k, count]) => {
  const [fromType, toType, edgeType] = k.split('|');
  return { fromType, toType, edgeType, count };
});

// ---------- E. Inter-Group Import Frequency ----------
const interGroupMap = {};
for (const edge of importEdges) {
  const gSrc = groupNameById[edge.source];
  const gTgt = groupNameById[edge.target];
  if (gSrc === undefined || gTgt === undefined || gSrc === gTgt) continue;
  const key = gSrc + '|' + gTgt;
  interGroupMap[key] = (interGroupMap[key] || 0) + 1;
}
const interGroupImports = Object.entries(interGroupMap).map(([k, count]) => {
  const [from, to] = k.split('|');
  return { from, to, count };
});

// ---------- F. Intra-Group Import Density ----------
const intraGroupDensity = {};
for (const g of Object.keys(directoryGroups)) {
  let internalEdges = 0;
  let totalEdges = 0;
  for (const edge of importEdges) {
    const gSrc = groupNameById[edge.source];
    const gTgt = groupNameById[edge.target];
    if (gSrc === g || gTgt === g) {
      totalEdges++;
      if (gSrc === g && gTgt === g) internalEdges++;
    }
  }
  intraGroupDensity[g] = {
    internalEdges,
    totalEdges,
    density: totalEdges > 0 ? Number((internalEdges / totalEdges).toFixed(3)) : 0,
  };
}

// ---------- G. Directory Pattern Matching ----------
const dirPatternMap = {
  routes: 'api', api: 'api', controllers: 'api', endpoints: 'api', handlers: 'api',
  services: 'service', core: 'service', lib: 'service', domain: 'service', logic: 'service',
  models: 'data', db: 'data', data: 'data', persistence: 'data', repository: 'data', entities: 'data',
  components: 'ui', views: 'ui', pages: 'ui', ui: 'ui', layouts: 'ui', screens: 'ui',
  middleware: 'middleware', plugins: 'middleware', interceptors: 'middleware', guards: 'middleware',
  utils: 'utility', helpers: 'utility', common: 'utility', shared: 'utility', tools: 'utility',
  config: 'config', constants: 'config', env: 'config', settings: 'config',
  __tests__: 'test', test: 'test', tests: 'test', spec: 'test', specs: 'test',
  types: 'types', interfaces: 'types', schemas: 'types', contracts: 'types', dtos: 'types',
  hooks: 'hooks',
  store: 'state', state: 'state', reducers: 'state', actions: 'state', slices: 'state',
  assets: 'assets', static: 'assets', public: 'assets',
  migrations: 'data',
  management: 'config', commands: 'config',
  templatetags: 'utility',
  signals: 'service',
  serializers: 'api',
  cmd: 'entry',
  internal: 'service',
  pkg: 'utility',
  dto: 'types', request: 'types', response: 'types',
  entity: 'data',
  controller: 'api',
  routers: 'api',
  composables: 'service',
  blueprints: 'api',
  mailers: 'service', jobs: 'service', channels: 'service',
  bin: 'entry',
  docs: 'documentation', documentation: 'documentation', wiki: 'documentation',
  deploy: 'infrastructure', deployment: 'infrastructure', infra: 'infrastructure', infrastructure: 'infrastructure',
  '.github': 'ci-cd', '.gitlab': 'ci-cd', '.circleci': 'ci-cd',
  k8s: 'infrastructure', kubernetes: 'infrastructure', helm: 'infrastructure', charts: 'infrastructure',
  terraform: 'infrastructure', tf: 'infrastructure',
  docker: 'infrastructure',
  sql: 'data', database: 'data', schema: 'data',
};

const patternMatches = {};
for (const g of Object.keys(directoryGroups)) {
  const lower = g.toLowerCase();
  if (dirPatternMap[lower]) {
    patternMatches[g] = dirPatternMap[lower];
  }
}

// File-level pattern overrides (informational; not reassigning groups, just noting)
const fileLevelPatterns = {};
for (const node of fileNodes) {
  const fp = node.filePath || '';
  const fname = node.name || path.basename(fp);
  let label = null;
  if (/\.test\.|\.spec\.|^test_|_test\.go$|Test\.java$|_spec\.rb$|Test\.php$|Tests\.cs$/.test(fname)) {
    label = 'test';
  } else if (/\.d\.ts$/.test(fname)) {
    label = 'types';
  } else if (fname === 'index.ts' || fname === 'index.js' || fname === '__init__.py') {
    label = 'entry';
  } else if (fname === 'manage.py' && dirOf(fp) === '') {
    label = 'entry';
  } else if (fname === 'wsgi.py' || fname === 'asgi.py') {
    label = 'config';
  } else if (fname === 'main.go' && /^cmd\//.test(fp)) {
    label = 'entry';
  } else if ((fname === 'main.rs' || fname === 'lib.rs') && /^src\//.test(fp)) {
    label = 'entry';
  } else if (fname === 'Application.java' || fname === 'Program.cs') {
    label = 'entry';
  } else if (fname === 'config.ru') {
    label = 'entry';
  } else if (['Cargo.toml', 'go.mod', 'Gemfile', 'pom.xml', 'build.gradle', 'composer.json'].includes(fname)) {
    label = 'config';
  } else if (fname === 'Dockerfile' || /^docker-compose\./.test(fname)) {
    label = 'infrastructure';
  } else if (/\.tf$/.test(fname) || /\.tfvars$/.test(fname)) {
    label = 'infrastructure';
  } else if (/^\.github\/workflows\//.test(fp) || fname === '.gitlab-ci.yml' || fname === 'Jenkinsfile') {
    label = 'ci-cd';
  } else if (/\.sql$/.test(fname)) {
    label = 'data';
  } else if (/\.graphql$|\.gql$|\.proto$/.test(fname)) {
    label = 'types';
  } else if (/\.md$|\.rst$/.test(fname)) {
    label = 'documentation';
  } else if (fname === 'Makefile') {
    label = 'infrastructure';
  }
  if (label) fileLevelPatterns[node.id] = label;
}

// Also check *Application.java, *Config.java, *Filter.java specifically (Spring Boot addendum handled in phase 2)
for (const node of fileNodes) {
  const fname = node.name || '';
  if (/Application\.java$/.test(fname)) fileLevelPatterns[node.id] = fileLevelPatterns[node.id] || 'entry';
  if (/Config\.java$|Configuration\.java$/.test(fname)) fileLevelPatterns[node.id] = fileLevelPatterns[node.id] || 'config';
  if (/Filter\.java$|Interceptor\.java$|Advice\.java$/.test(fname)) fileLevelPatterns[node.id] = fileLevelPatterns[node.id] || 'middleware';
}

// ---------- H. Deployment Topology Detection ----------
const infraFiles = [];
let hasDockerfile = false, hasCompose = false, hasK8s = false, hasTerraform = false, hasCI = false;
for (const node of fileNodes) {
  const fp = node.filePath || '';
  const fname = node.name || '';
  if (fname === 'Dockerfile' || /^Dockerfile\./.test(fname)) { hasDockerfile = true; infraFiles.push(fp); }
  if (/^docker-compose\./.test(fname)) { hasCompose = true; infraFiles.push(fp); }
  if (/\.ya?ml$/.test(fname) && /k8s|kubernetes/i.test(fp)) { hasK8s = true; infraFiles.push(fp); }
  if (/\.tf$/.test(fname) || /\.tfvars$/.test(fname)) { hasTerraform = true; infraFiles.push(fp); }
  if (/^\.github\/workflows\//.test(fp) || fname === '.gitlab-ci.yml' || fname === 'Jenkinsfile') { hasCI = true; infraFiles.push(fp); }
}

const deploymentTopology = {
  hasDockerfile,
  hasCompose,
  hasK8s,
  hasTerraform,
  hasCI,
  infraFiles: [...new Set(infraFiles)],
};

// ---------- I. Data Pipeline Detection ----------
const schemaFiles = [];
const migrationFiles = [];
const dataModelFiles = [];
const apiHandlerFiles = [];
for (const node of fileNodes) {
  const fp = node.filePath || '';
  const fname = node.name || '';
  const tags = node.tags || [];
  if (/\.sql$/.test(fname) || /\.graphql$|\.gql$|\.proto$|\.prisma$/.test(fname)) schemaFiles.push(fp);
  if (/migrations\//.test(fp)) migrationFiles.push(fp);
  if (tags.includes('data') || /models?\//.test(fp) || /entity|entities/.test(fp)) dataModelFiles.push(fp);
  if (tags.includes('api-handler') || /routes|controllers|api/.test(fp)) apiHandlerFiles.push(fp);
}

const dataPipeline = {
  schemaFiles: [...new Set(schemaFiles)],
  migrationFiles: [...new Set(migrationFiles)],
  dataModelFiles: [...new Set(dataModelFiles)],
  apiHandlerFiles: [...new Set(apiHandlerFiles)],
};

// ---------- J. Documentation Coverage ----------
const docFiles = fileNodes.filter((n) => n.type === 'document');
const groupsWithDocsSet = new Set();
// A doc "covers" a group if allEdges has a documents-type edge from a document node to a file in that group
for (const edge of allEdges) {
  if (edge.type !== 'documents') continue;
  if (nodeTypeById[edge.source] !== 'document') continue;
  const g = groupNameById[edge.target];
  if (g) groupsWithDocsSet.add(g);
}
const codeGroups = Object.keys(directoryGroups).filter((g) => {
  // exclude groups that are entirely non-code (document/config-only groups) for ratio purposes is optional;
  // spec asks total groups = directory groups
  return true;
});
const totalGroups = codeGroups.length;
const groupsWithDocs = codeGroups.filter((g) => groupsWithDocsSet.has(g)).length;
const undocumentedGroups = codeGroups.filter((g) => !groupsWithDocsSet.has(g));

const docCoverage = {
  groupsWithDocs,
  totalGroups,
  coverageRatio: totalGroups > 0 ? Number((groupsWithDocs / totalGroups).toFixed(3)) : 0,
  undocumentedGroups,
};

// ---------- K. Dependency Direction ----------
const dependencyDirection = [];
const seenPairs = new Set();
for (const { from, to, count } of interGroupImports) {
  const reverseKey = to + '|' + from;
  const forwardKey = from + '|' + to;
  if (seenPairs.has(forwardKey) || seenPairs.has(reverseKey)) continue;
  const reverseCount = interGroupMap[reverseKey] || 0;
  if (count > reverseCount) {
    dependencyDirection.push({ dependent: from, dependsOn: to });
  } else if (reverseCount > count) {
    dependencyDirection.push({ dependent: to, dependsOn: from });
  }
  seenPairs.add(forwardKey);
  seenPairs.add(reverseKey);
}

// ---------- File Stats ----------
const filesPerGroup = {};
for (const [g, ids] of Object.entries(directoryGroups)) filesPerGroup[g] = ids.length;

const nodeTypeCounts = {};
for (const [t, ids] of Object.entries(nodeTypeGroups)) nodeTypeCounts[t] = ids.length;

const fileStats = {
  totalFileNodes: fileNodes.length,
  filesPerGroup,
  nodeTypeCounts,
};

// ---------- Output ----------
const result = {
  scriptCompleted: true,
  directoryGroups,
  nodeTypeGroups,
  crossCategoryEdges,
  interGroupImports,
  intraGroupDensity,
  patternMatches,
  fileLevelPatterns,
  deploymentTopology,
  dataPipeline,
  docCoverage,
  dependencyDirection,
  fileStats,
  fileFanIn,
  fileFanOut,
};

try {
  fs.writeFileSync(outputPath, JSON.stringify(result, null, 2));
} catch (e) {
  fail('Failed to write output: ' + e.message);
}

console.log('Analysis complete. Wrote results to ' + outputPath);
process.exit(0);
