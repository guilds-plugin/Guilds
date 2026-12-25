import { appendFile, readdir, readFile } from 'node:fs/promises';
import { basename, join } from 'node:path';

const testDirectory = new URL('./tests/', import.meta.url);
const preflightPath = new URL('./plugins/guilds-preflight.spec.ts', import.meta.url);
const preflightFile = 'guilds-preflight.spec.js';
const preflightBasename = preflightFile.slice(0, -'.spec.js'.length);
const maxShards = 4;

// Durations from the most recent complete run, in seconds. New specs start at the median.
const measuredSeconds = new Map([
    ['admin', 14.7],
    ['alliances', 49.2],
    ['bank', 52.6],
    ['chat', 35.4],
    ['codes', 30.2],
    ['cooldowns', 81.5],
    ['gui', 97.7],
    ['homes', 167.7],
    ['language', 4.7],
    ['lifecycle', 51.6],
    ['membership', 70.9],
    ['roles', 30.6],
]);
const fallbackSeconds = 50.4;

async function sourceFiles() {
    return (await readdir(testDirectory))
        .filter((file) => file.endsWith('.spec.ts'))
        .map((file) => file.slice(0, -'.spec.ts'.length))
        .sort();
}

function assertFilterNamesDoNotCollide(files) {
    for (let left = 0; left < files.length; left++) {
        for (let right = left + 1; right < files.length; right++) {
            const a = files[left];
            const b = files[right];
            if (a.includes(b) || b.includes(a)) {
                throw new Error(`Plugwright substring filters collide: '${a}' and '${b}'`);
            }
        }
    }
}

function readLiteral(source, index, path) {
    while (/\s/.test(source[index] ?? '')) index++;
    const quote = source[index];
    if (quote !== "'" && quote !== '"') {
        throw new Error(`Expected a literal test name in ${path} at byte ${index}`);
    }

    index++;
    let value = '';
    while (index < source.length) {
        const character = source[index++];
        if (character === '\\') {
            const escaped = source[index++];
            if (escaped === undefined) break;
            if (escaped === 'u' && /^[a-f\d]{4}/i.test(source.slice(index, index + 4))) {
                value += String.fromCharCode(Number.parseInt(source.slice(index, index + 4), 16));
                index += 4;
            } else if (escaped === 'x' && /^[a-f\d]{2}/i.test(source.slice(index, index + 2))) {
                value += String.fromCharCode(Number.parseInt(source.slice(index, index + 2), 16));
                index += 2;
            } else {
                value += ({ n: '\n', r: '\r', t: '\t' })[escaped] ?? escaped;
            }
        } else if (character === quote) {
            return { value, end: index };
        } else {
            value += character;
        }
    }
    throw new Error(`Unclosed test name in ${path}`);
}

function closingBrace(source, open) {
    let depth = 1;
    for (let index = open + 1; index < source.length;) {
        const character = source[index];
        const next = source[index + 1];
        if (character === '/' && next === '/') {
            index = source.indexOf('\n', index + 2);
            if (index === -1) return -1;
        } else if (character === '/' && next === '*') {
            const end = source.indexOf('*/', index + 2);
            if (end === -1) return -1;
            index = end + 2;
        } else if (character === "'" || character === '"' || character === '`') {
            const quote = character;
            index++;
            while (index < source.length) {
                if (source[index] === '\\') index += 2;
                else if (source[index++] === quote) break;
            }
        } else {
            if (character === '{') depth++;
            else if (character === '}' && --depth === 0) return index;
            index++;
        }
    }
    return -1;
}

function testNames(source, path) {
    const groups = [];
    const describeCalls = /\bdescribe(?:\.[a-zA-Z_$][\w$]*)?\s*\(/g;
    let groupMatch;
    while ((groupMatch = describeCalls.exec(source)) !== null) {
        const literal = readLiteral(source, describeCalls.lastIndex, path);
        const arrow = source.indexOf('=>', literal.end);
        const open = source.indexOf('{', arrow + 2);
        if (arrow === -1 || open === -1) throw new Error(`Unsupported describe block in ${path}`);
        const close = closingBrace(source, open);
        if (close === -1) throw new Error(`Unclosed describe block in ${path}`);
        groups.push({ name: literal.value, open, close });
    }

    const tests = [];
    const calls = /\btest(?:\.(?:serial|skip|only))?\s*\(/g;
    let match;

    while ((match = calls.exec(source)) !== null) {
        const literal = readLiteral(source, calls.lastIndex, path);
        if (literal.value.length === 0) throw new Error(`Invalid test name in ${path}`);
        const enclosing = groups
            .filter((group) => group.open < match.index && match.index < group.close)
            .sort((a, b) => a.open - b.open)
            .map((group) => group.name);
        tests.push([...enclosing, literal.value].join(' > '));
    }

    return tests;
}

async function expectedTestIds(files) {
    const main = new Set();
    const preflight = new Set();
    for (const sourceFile of files.map((file) => join(testDirectory.pathname, `${file}.spec.ts`))) {
        const compiledFile = basename(sourceFile).replace(/\.ts$/, '.js');
        const names = testNames(await readFile(sourceFile, 'utf8'), sourceFile);
        if (names.length === 0) throw new Error(`No tests found in ${sourceFile}`);
        for (const name of names) {
            const id = `${compiledFile}\0${name}`;
            if (main.has(id)) throw new Error(`Duplicate source test identifier: ${compiledFile} / ${name}`);
            main.add(id);
        }
    }
    const preflightNames = testNames(await readFile(preflightPath, 'utf8'), preflightPath.pathname);
    for (const name of preflightNames) {
        const id = `${preflightFile}\0${name}`;
        if (preflight.has(id)) throw new Error(`Duplicate source preflight identifier: ${name}`);
        preflight.add(id);
    }
    if (preflight.size === 0) throw new Error('No Guilds preflight tests were found');
    return { main, preflight };
}

async function createPlan() {
    const files = await sourceFiles();
    if (files.length === 0) throw new Error('No E2E spec files were found');
    assertFilterNamesDoNotCollide(files);
    // The plugin runs preflight outside testFiles filtering, but sharing its report basename
    // with a main spec would make coverage ambiguous.
    if (files.includes(preflightBasename)) {
        throw new Error(`A main spec basename collides with Plugwright preflight filter '${preflightBasename}'`);
    }

    const shardCount = Math.min(maxShards, files.length);
    const shards = Array.from({ length: shardCount }, (_, index) => ({
        id: `shard-${index + 1}`,
        files: [],
        weightSeconds: 0,
    }));
    const weights = new Map(files.map((file) => [file, measuredSeconds.get(file) ?? fallbackSeconds]));

    // Longest-processing-time first, assigned to the currently lightest shard.
    for (const file of [...files].sort((a, b) => weights.get(b) - weights.get(a) || a.localeCompare(b))) {
        const shard = [...shards].sort((a, b) => a.weightSeconds - b.weightSeconds || a.id.localeCompare(b.id))[0];
        shard.files.push(file);
        shard.weightSeconds += weights.get(file);
    }

    const assigned = shards.flatMap((shard) => shard.files);
    if (new Set(assigned).size !== files.length || files.some((file) => !assigned.includes(file))) {
        throw new Error('Every discovered E2E spec must be assigned exactly once');
    }
    for (const shard of shards) shard.weightSeconds = Math.round(shard.weightSeconds * 10) / 10;
    const expected = await expectedTestIds(files);
    return { files, shards, expected };
}

async function writeMatrix() {
    const { files, shards } = await createPlan();
    if (!process.env.GITHUB_OUTPUT) throw new Error('GITHUB_OUTPUT is required');
    await appendFile(process.env.GITHUB_OUTPUT, `shards=${JSON.stringify(shards)}\n`);
    console.log(`Planned ${shards.length} shards for ${files.length} discovered specs`);
    for (const shard of shards) console.log(`${shard.id}: ${shard.weightSeconds.toFixed(1)}s estimate (${shard.files.join(', ')})`);
}

async function verifyReports(reportRoot) {
    const { shards, expected } = await createPlan();
    const actualIds = new Set();
    let referencePreflight = null;
    let passed = 0;
    let failed = 0;
    let skipped = 0;

    for (const shard of shards) {
        const artifact = join(reportRoot, `e2e-shard-${shard.id}`);
        const reportPath = join(artifact, 'build', 'reports', 'plugwright', 'local.json');
        const report = JSON.parse(await readFile(reportPath, 'utf8'));
        if (!Array.isArray(report.tests)) throw new Error(`Missing tests array for ${shard.id}`);

        const expectedShardFiles = new Set(shard.files.map((file) => `${file}.spec.js`));
        const seenShardIds = new Set();
        const preflightIds = new Set();
        const shardCounts = { total: 0, passed: 0, failed: 0, skipped: 0 };

        for (const test of report.tests) {
            if (typeof test.file !== 'string' || typeof test.name !== 'string') {
                throw new Error(`Malformed test result in ${shard.id}`);
            }
            const file = basename(test.file);
            const id = `${file}\0${test.name}`;
            if (file === preflightFile) {
                if (preflightIds.has(id)) throw new Error(`Duplicate preflight result in ${shard.id}`);
                preflightIds.add(id);
            } else {
                if (!expectedShardFiles.has(file)) throw new Error(`Unexpected test file '${file}' in ${shard.id}`);
                if (seenShardIds.has(id)) throw new Error(`Duplicate test result for ${file} in ${shard.id}`);
                seenShardIds.add(id);
                if (actualIds.has(id)) throw new Error(`Duplicate main test result for ${file}`);
                actualIds.add(id);
            }

            shardCounts.total++;
            if (test.status === 'pass') {
                passed++;
                shardCounts.passed++;
            } else if (test.status === 'fail') {
                failed++;
                shardCounts.failed++;
            } else if (test.status === 'skip') {
                shardCounts.skipped++;
                throw new Error(`Unexpected skipped test in ${shard.id}: ${file} / ${test.name}`);
            } else {
                throw new Error(`Unknown test status in ${shard.id}: ${test.status}`);
            }
        }

        for (const key of Object.keys(shardCounts)) {
            if (report.summary?.[key] !== shardCounts[key]) {
                throw new Error(`Report summary '${key}' does not match test rows in ${shard.id}`);
            }
        }

        for (const file of expectedShardFiles) {
            if (![...seenShardIds].some((id) => id.startsWith(`${file}\0`))) {
                throw new Error(`No test results for '${file}' in ${shard.id}`);
            }
        }
        if (referencePreflight === null) referencePreflight = preflightIds;
        else if (
            preflightIds.size !== referencePreflight.size ||
            [...preflightIds].some((id) => !referencePreflight.has(id))
        ) {
            throw new Error(`Guilds preflight results differ in ${shard.id}`);
        }
    }

    const missing = [...expected.main].filter((id) => !actualIds.has(id));
    const unexpected = [...actualIds].filter((id) => !expected.main.has(id));
    const missingPreflight = [...expected.preflight].filter((id) => !referencePreflight.has(id));
    const unexpectedPreflight = [...referencePreflight].filter((id) => !expected.preflight.has(id));
    if (
        missing.length > 0 ||
        unexpected.length > 0 ||
        missingPreflight.length > 0 ||
        unexpectedPreflight.length > 0 ||
        actualIds.size !== expected.main.size
    ) {
        const describe = (ids) => ids.slice(0, 5).map((id) => id.replace('\0', ' / ')).join('; ');
        throw new Error(
            `Main test identifiers differ from source (${missing.length} missing: ${describe(missing)}; ` +
            `${unexpected.length} unexpected: ${describe(unexpected)})`,
        );
    }

    console.log(`Verified ${actualIds.size} unique main test identifiers across ${shards.length} shards`);
    console.log(`Verified ${referencePreflight.size} Guilds preflight identifiers on every shard`);
    console.log(`Results: ${passed} passed, ${failed} failed, ${skipped} skipped`);
}

const [mode, reportRoot] = process.argv.slice(2);
if (mode === 'matrix') await writeMatrix();
else if (mode === 'verify' && reportRoot) await verifyReports(reportRoot);
else throw new Error('Usage: plan-shards.mjs matrix | verify <report-directory>');
