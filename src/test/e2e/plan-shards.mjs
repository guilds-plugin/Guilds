import { appendFile, readdir, readFile } from 'node:fs/promises';
import { basename, join } from 'node:path';

const testDirectory = new URL('./tests/', import.meta.url);
const preflightFile = 'guilds-preflight.spec.js';

// The split follows measured file durations from the latest complete E2E report.
// Use exact basenames because Plugwright matches testFiles as case-sensitive substrings.
const shards = [
    { id: 'slow-files', files: ['homes', 'gui', 'cooldowns'] },
    {
        id: 'remaining-files',
        files: ['membership', 'bank', 'lifecycle', 'alliances', 'chat', 'roles', 'codes', 'admin', 'language'],
    },
];

async function sourceFiles() {
    return (await readdir(testDirectory))
        .filter((file) => file.endsWith('.spec.ts'))
        .map((file) => file.slice(0, -'.spec.ts'.length))
        .sort();
}

async function validatePlan() {
    const available = await sourceFiles();
    const owners = new Map();

    for (const shard of shards) {
        if (!/^[a-z0-9-]+$/.test(shard.id)) throw new Error(`Invalid shard id: ${shard.id}`);
        if (shard.files.length === 0) throw new Error(`Shard ${shard.id} has no files`);

        for (const pattern of shard.files) {
            const matches = available.filter((file) => file.includes(pattern));
            if (matches.length !== 1 || matches[0] !== pattern) {
                throw new Error(`Filter '${pattern}' must match exactly one spec basename; matched ${matches.length}`);
            }
            const previous = owners.get(pattern);
            if (previous) throw new Error(`Spec '${pattern}' appears in both ${previous} and ${shard.id}`);
            owners.set(pattern, shard.id);
        }
    }

    const unassigned = available.filter((file) => !owners.has(file));
    if (unassigned.length > 0) throw new Error(`Unassigned E2E specs: ${unassigned.join(', ')}`);

    return shards;
}

async function writeMatrix() {
    const matrix = await validatePlan();
    if (!process.env.GITHUB_OUTPUT) throw new Error('GITHUB_OUTPUT is required');
    await appendFile(process.env.GITHUB_OUTPUT, `shards=${JSON.stringify(matrix)}\n`);
    console.log(`Planned ${matrix.length} E2E shards covering ${[...ownersOf(matrix)].length} spec files`);
}

function ownersOf(matrix) {
    return matrix.flatMap((shard) => shard.files);
}

async function verifyReports(reportRoot) {
    const matrix = await validatePlan();
    const reportIds = new Set();
    let mainTestCount = 0;
    let referencePreflight = null;

    for (const shard of matrix) {
        const artifact = join(reportRoot, `e2e-shard-${shard.id}`);
        const reportPath = join(artifact, 'build', 'reports', 'plugwright', 'local.json');
        const report = JSON.parse(await readFile(reportPath, 'utf8'));
        if (!Array.isArray(report.tests)) throw new Error(`Missing tests array for ${shard.id}`);

        const expectedFiles = new Set(shard.files.map((file) => `${file}.spec.js`));
        const seenFiles = new Set();
        const preflightIds = new Set();

        for (const test of report.tests) {
            if (typeof test.file !== 'string' || typeof test.name !== 'string') {
                throw new Error(`Malformed test result in ${shard.id}`);
            }
            const file = basename(test.file);
            if (file === preflightFile) {
                const id = `${file}\0${test.name}`;
                if (preflightIds.has(id)) throw new Error(`Duplicate preflight result in ${shard.id}`);
                preflightIds.add(id);
                continue;
            }
            if (!expectedFiles.has(file)) throw new Error(`Unexpected test file '${file}' in ${shard.id}`);

            seenFiles.add(file);
            const id = `${file}\0${test.name}`;
            if (reportIds.has(id)) throw new Error(`Duplicate main test result for ${file}`);
            reportIds.add(id);
            mainTestCount++;
        }

        for (const file of expectedFiles) {
            if (!seenFiles.has(file)) throw new Error(`No test results for '${file}' in ${shard.id}`);
        }
        if (preflightIds.size === 0) throw new Error(`No Guilds preflight results in ${shard.id}`);
        if (referencePreflight === null) referencePreflight = preflightIds;
        else if (
            preflightIds.size !== referencePreflight.size ||
            [...preflightIds].some((id) => !referencePreflight.has(id))
        ) {
            throw new Error(`Guilds preflight results differ in ${shard.id}`);
        }
    }

    console.log(`Verified ${mainTestCount} unique main test results across ${matrix.length} shards`);
    console.log(`Verified ${referencePreflight.size} Guilds preflight results on every shard`);
}

const [mode, reportRoot] = process.argv.slice(2);
if (mode === 'matrix') await writeMatrix();
else if (mode === 'verify' && reportRoot) await verifyReports(reportRoot);
else throw new Error('Usage: plan-shards.mjs matrix | verify <report-directory>');
