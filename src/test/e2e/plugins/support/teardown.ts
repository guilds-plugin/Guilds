import { afterEach } from '@plugwright/runner';

/**
 * Teardown failures, surfaced by a spec-level `afterEach`.
 *
 * The guild cleanup finalizer in fixtures.ts runs through `ctx.cleanup`, and the runner only
 * logs finalizer errors — it never flips the test result for them. A spec-level `afterEach`
 * hook is different: its errors are stored as the test's own error and fail that test. Recording
 * the failure here and throwing it from the hook therefore attributes a leaked guild to the test
 * that leaked it, including when that test is the last one in the run — the case a
 * next-test `beforeEach` bridge can never reach.
 *
 * The hook has to be registered by each spec file itself: the runner resets its hook registry
 * before importing each file, so a hook registered from plugin code is wiped before any spec
 * loads. `registerTeardownGuard()` is called at the top of every spec for exactly that reason.
 */
let teardownFailure: string | null = null;

/** Records a cleanup failure for the spec-level guard to throw at the end of the current test. */
export function recordTeardownFailure(message: string): void {
    teardownFailure = teardownFailure === null ? message : `${teardownFailure}\n${message}`;
}

export function registerTeardownGuard(): void {
    afterEach(() => {
        const failure = teardownFailure;
        teardownFailure = null;
        if (failure !== null) {
            throw new Error(failure);
        }
    });
}
