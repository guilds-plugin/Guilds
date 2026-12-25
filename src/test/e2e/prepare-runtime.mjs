import { copyFile, mkdir, readFile, rm, writeFile } from 'node:fs/promises';
import { createHash } from 'node:crypto';
import { dirname, join } from 'node:path';

const root = process.cwd();
const lockPath = join(root, 'src/test/e2e/runtime-pins.json');
const runDirectory = join(root, 'src/test/e2e/generated/local/run');

async function sha256(path) {
    return createHash('sha256').update(await readFile(path)).digest('hex');
}

async function readPins() {
    const pins = JSON.parse(await readFile(lockPath, 'utf8'));
    if (!Number.isInteger(pins.paperBuild) || !/^\d+\.\d+\.\d+$/.test(pins.minecraftVersion)) {
        throw new Error('Runtime lock must include an exact Minecraft version and Paper build');
    }
    if (!pins.files || Object.keys(pins.files).length === 0) throw new Error('Runtime lock has no files');
    for (const [path, digest] of Object.entries(pins.files)) {
        if (path.startsWith('/') || path.split('/').includes('..') || !/^[a-f0-9]{64}$/.test(digest)) {
            throw new Error(`Invalid runtime lock entry: ${path}`);
        }
    }
    return pins;
}

async function verifyFiles(directory, pins) {
    for (const [relativePath, expected] of Object.entries(pins.files)) {
        const path = join(directory, relativePath);
        const actual = await sha256(path);
        if (actual !== expected) throw new Error(`SHA-256 mismatch for ${relativePath}: expected ${expected}, got ${actual}`);
    }
}

async function pack(outputDirectory) {
    const pins = await readPins();
    const marker = (await readFile(join(runDirectory, '.minecraft-version'), 'utf8')).trim();
    if (marker !== pins.minecraftVersion) throw new Error(`Provisioned Minecraft version ${marker} does not match the runtime lock`);

    await rm(outputDirectory, { recursive: true, force: true });
    await mkdir(outputDirectory, { recursive: true });
    for (const relativePath of Object.keys(pins.files)) {
        const destination = join(outputDirectory, relativePath);
        await mkdir(dirname(destination), { recursive: true });
        await copyFile(join(runDirectory, relativePath), destination);
    }
    await verifyFiles(outputDirectory, pins);
    await writeFile(join(outputDirectory, 'manifest.json'), `${JSON.stringify(pins, null, 2)}\n`);
    console.log(`Packed ${Object.keys(pins.files).length} verified immutable runtime files for Paper ${pins.minecraftVersion} build ${pins.paperBuild}`);
}

async function verifyAndStage(artifactDirectory) {
    await verifyArtifact(artifactDirectory);
    const pins = await readPins();

    const paperPath = join(runDirectory, 'server.jar');
    await mkdir(runDirectory, { recursive: true });
    await copyFile(join(artifactDirectory, 'server.jar'), paperPath);
    await writeFile(join(runDirectory, '.minecraft-version'), `${pins.minecraftVersion}\n`);
    console.log(`Verified and staged ${Object.keys(pins.files).length} immutable runtime files`);
}

async function verifyArtifact(artifactDirectory) {
    const pins = await readPins();
    const manifest = JSON.parse(await readFile(join(artifactDirectory, 'manifest.json'), 'utf8'));
    if (JSON.stringify(manifest) !== JSON.stringify(pins)) throw new Error('Runtime artifact manifest does not match the committed lock');
    await verifyFiles(artifactDirectory, pins);
    console.log(`Verified ${Object.keys(pins.files).length} immutable runtime files for Paper ${pins.minecraftVersion} build ${pins.paperBuild}`);
}

const [mode, directory] = process.argv.slice(2);
if (mode === 'pack' && directory) await pack(join(root, directory));
else if (mode === 'verify' && directory) await verifyArtifact(join(root, directory));
else if (mode === 'verify-stage' && directory) await verifyAndStage(join(root, directory));
else throw new Error('Usage: prepare-runtime.mjs pack <output-directory> | verify <artifact-directory> | verify-stage <artifact-directory>');
