// Reads JaCoCo's XML report, prints the line coverage and fails below the minimums. Used by bin/coverage.
//
//   node test/coverage.mjs build/coverage/jacoco.xml [--lines File.java]   (--lines: the uncovered lines of a file)
import { readFileSync } from 'node:fs';

const MIN_TOTAL = 96.4;
const MIN_TOOLS = 96.8;

// Studio, the Admin Console, the project format and what lynj new, make:* and ui:* write
const TOOLS = [
  'dev/lyn/LynStudio.java', 'dev/lyn/LynConfig.java', 'dev/lyn/ComponentGraph.java', 'dev/lyn/admin/', 'dev/lyn/studio/',
  'dev/lyn/ui/', 'dev/lyn/cli/',
];

const xml = readFileSync(process.argv[2], 'utf8');
const files = new Map(); // path -> {covered, missed, lines: uncovered line numbers}
for (const [, pkg, body] of xml.matchAll(/<package name="([^"]*)">([\s\S]*?)<\/package>/g)) {
  for (const [, name, inner] of body.matchAll(/<sourcefile name="([^"]*)">([\s\S]*?)<\/sourcefile>/g)) {
    const f = { covered: 0, missed: 0, lines: [] };
    for (const [, nr, ci] of inner.matchAll(/<line nr="(\d+)" mi="\d+" ci="(\d+)"/g)) {
      if (Number(ci) > 0) f.covered++;
      else { f.missed++; f.lines.push(Number(nr)); }
    }
    files.set(`${pkg}/${name}`, f);
  }
}

const sum = (keep) => {
  let covered = 0, missed = 0;
  for (const [path, f] of files) if (keep(path)) { covered += f.covered; missed += f.missed; }
  return { covered, total: covered + missed, percent: covered + missed ? (100 * covered) / (covered + missed) : 100 };
};
const isTool = (path) => TOOLS.some((t) => path.startsWith(t));

const only = process.argv.indexOf('--lines');
if (only > 0) {
  for (const [path, f] of files) if (path.endsWith('/' + process.argv[only + 1])) console.log(path, f.lines.join(' '));
  process.exit(0);
}

console.log('Line coverage of src/main/java');
for (const [path, f] of [...files].sort()) {
  const total = f.covered + f.missed;
  if (total) console.log(`  ${((100 * f.covered) / total).toFixed(1).padStart(5)}%  ${String(f.covered).padStart(5)}/${String(total).padEnd(5)} ${isTool(path) ? '*' : ' '} ${path}`);
}
const all = sum(() => true);
const tools = sum(isTool);
const show = (s) => `${s.percent.toFixed(2)}% (${s.covered}/${s.total} lines)`;
console.log(`Whole library: ${show(all)}, minimum ${MIN_TOTAL}%`);
console.log(`* Studio, Admin Console, project format, UI kit, CLI: ${show(tools)}, minimum ${MIN_TOOLS}%`);
if (all.percent < MIN_TOTAL || tools.percent < MIN_TOOLS) {
  console.error('Line coverage is below the minimum: add tests that check what the new code does.');
  process.exit(1);
}
