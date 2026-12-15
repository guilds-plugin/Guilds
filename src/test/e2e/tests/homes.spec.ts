import { expect, test } from '@plugwright/runner';
import { commandWithout, expectEither, expectNeverSeen, expectReceived } from '../plugins/support/assertions.js';
import { SETHOME_COST } from '../plugins/support/fixtures.js';
import { MSG } from '../plugins/support/expected.js';
import {
    GUI,
    ITEM,
    contentItems,
    hasLoreFragment,
    loreNumbers,
    openGui,
    teleportAndSettle,
} from '../plugins/support/state.js';
import { secondsRemaining, sleep, stripColors } from '../plugins/support/text.js';

/**
 * Guild homes: setting one costs the bank, teleporting to it moves the player, deleting it works,
 * and each is gated by a cooldown and a role.
 *
 * Positions are asserted with `toBeNear` on the bot's own coordinates rather than by trusting the
 * "You've teleported" line: a plugin that says it teleported and does not would otherwise pass.
 */

/** Somewhere flat, high above the terrain, well clear of spawn. */
const HOME = { x: 320, y: 90, z: -240 };
const ELSEWHERE = { x: -320, y: 90, z: 240 };

/**
 * Builds a dry stone platform with cleared headroom at a teleport spot. Terrain at a fixed
 * coordinate varies with the world seed: without this a bot can settle in water, inside tree
 * leaves or on a slope, then drown, suffocate or drift during a warmup window.
 */
async function platformAt(guilds: any, x: number, z: number): Promise<void> {
    await guilds.console(`fill ${x - 2} 63 ${z - 2} ${x + 2} 63 ${z + 2} minecraft:stone`);
    await guilds.console(`fill ${x - 2} 64 ${z - 2} ${x + 2} 68 ${z + 2} minecraft:air`);
}

test('a home can be set, teleported to and deleted', async ({ player, guilds }) => {
    const guild = await guilds.createGuild(player);
    // cost.sethome is charged from the bank, not from the player.
    await guilds.setBank(guild, SETHOME_COST);

    const home = await teleportAndSettle(player, HOME.x, HOME.y, HOME.z);
    const setting = player.getMessageBufferIndex();
    await guilds.run(player, '/guild sethome');
    await expectReceived(player, MSG.sethomeSuccess, setting);
    expect(await guilds.bankOf(guild)).toBe(0);

    await player.teleport(ELSEWHERE.x, ELSEWHERE.y, ELSEWHERE.z);

    const going = player.getMessageBufferIndex();
    await guilds.run(player, '/guild home');
    await expectReceived(player, MSG.homeTeleported, going);
    await expect(player).toBeNear(home.x, home.y, home.z, { tolerance: 1.5 });

    const deleting = player.getMessageBufferIndex();
    await guilds.run(player, '/guild delhome');
    await expectReceived(player, MSG.sethomeDeleted, deleting);

    await commandWithout(player, guilds, '/guild home', MSG.homeNoHomeSet, MSG.homeTeleported);
});

test('setting a home the bank cannot pay for is refused', async ({ player, guilds }) => {
    const guild = await guilds.createGuild(player);
    await player.teleport(HOME.x, HOME.y, HOME.z);

    // The bank is empty and cost.sethome is 25.
    await commandWithout(player, guilds, '/guild sethome', MSG.notEnoughBank, MSG.sethomeSuccess);

    // Nothing was set, so there is still nowhere to teleport to.
    await commandWithout(player, guilds, '/guild home', MSG.homeNoHomeSet, MSG.homeTeleported);
});

test('a second home cannot be set until the cooldown expires', async ({ player, guilds }) => {
    const guild = await guilds.createGuild(player);
    await guilds.setBank(guild, SETHOME_COST * 2);

    const home = await teleportAndSettle(player, HOME.x, HOME.y, HOME.z);
    await guilds.run(player, '/guild sethome');
    await expect(player).toHaveReceivedMessage(MSG.sethomeSuccess);

    await player.teleport(ELSEWHERE.x, ELSEWHERE.y, ELSEWHERE.z);

    // timers.cooldowns.sethome is short in the staged config, and has to outlast command latency.
    const refused = player.getMessageBufferIndex();
    await guilds.run(player, '/guild sethome');
    expect(await expectEither(player, refused, MSG.sethomeCooldown, MSG.sethomeSuccess)).toBe('expected');

    // The refusal says how long is left, so the wait is the plugin's own number rather than a
    // guess. Re-issuing sethome in the meantime would only start the cooldown again.
    // The refusal says how long is left, so the wait is the plugin's own number rather than a
    // guess. `getRemaining` reports whole seconds, so a margin is added on top: the real expiry
    // can be up to a second later than the number printed. Re-issuing sethome in the meantime
    // would only start the cooldown again.
    const wait = secondsRemaining(player.messageBuffer.slice(refused).join('\n'));
    expect(wait ?? 0).toBeGreaterThan(0);
    await sleep(((wait ?? 0) + 1.5) * 1000);

    const retried = player.getMessageBufferIndex();
    await guilds.run(player, '/guild sethome');
    await expectReceived(player, MSG.sethomeSuccess, retried);
    expect(await guilds.bankOf(guild)).toBe(0);
});

test('a second teleport home cannot happen until the cooldown expires', async ({ player, guilds }) => {
    const guild = await guilds.createGuild(player);
    await guilds.setBank(guild, SETHOME_COST);

    const home = await teleportAndSettle(player, HOME.x, HOME.y, HOME.z);
    await guilds.run(player, '/guild sethome');
    await expect(player).toHaveReceivedMessage(MSG.sethomeSuccess);

    await guilds.run(player, '/guild home');
    await expect(player).toHaveReceivedMessage(MSG.homeTeleported);

    await player.teleport(ELSEWHERE.x, ELSEWHERE.y, ELSEWHERE.z);

    const refused = player.getMessageBufferIndex();
    await guilds.run(player, '/guild home');
    expect(await expectEither(player, refused, MSG.homeCooldown, MSG.homeTeleported)).toBe('expected');
    // Still standing where they were: a refused teleport must not move anyone.
    expect(Math.abs(player.bot.entity.position.x - ELSEWHERE.x)).toBeLessThan(5);

    const wait = secondsRemaining(player.messageBuffer.slice(refused).join('\n'));
    expect(wait ?? 0).toBeGreaterThan(0);
    await sleep(((wait ?? 0) + 1.5) * 1000);

    const retried = player.getMessageBufferIndex();
    await guilds.run(player, '/guild home');
    await expectReceived(player, MSG.homeTeleported, retried);
    await expect(player).toBeNear(home.x, home.y, home.z, { tolerance: 1.5 });
});

test('a member without the change-home role cannot set or delete a home', async ({ player, createPlayer, guilds }) => {
    const guild = await guilds.createGuild(player);
    await guilds.setBank(guild, SETHOME_COST);
    const member = await createPlayer({ username: guilds.playerName() });
    await guilds.addMember(player, member, guild);

    await member.teleport(HOME.x, HOME.y, HOME.z);
    await commandWithout(member, guilds, '/guild sethome', MSG.roleNoPermission, MSG.sethomeSuccess);

    // The guild master sets one, and the member still cannot remove it.
    const home = await teleportAndSettle(player, HOME.x, HOME.y, HOME.z);
    await guilds.run(player, '/guild sethome');
    await expect(player).toHaveReceivedMessage(MSG.sethomeSuccess);

    await commandWithout(member, guilds, '/guild delhome', MSG.roleNoPermission, MSG.sethomeDeleted);

    // Going to the home is not role-gated at all — only setting and deleting one are — so the
    // member can follow the guild there even though they may not move the guild's home.
    await commandWithout(member, guilds, '/guild home', MSG.homeTeleported, MSG.roleNoPermission);
    await expect(member).toBeNear(home.x, home.y, home.z, { tolerance: 1.5 });
});

test('the info GUI shows the home and teleports to it', async ({ player, guilds }) => {
    const guild = await guilds.createGuild(player);
    await guilds.setBank(guild, SETHOME_COST);

    await openGui(player, '/guild info', GUI.info);
    // The home button is there, and guis.guild-info.home-empty is what an unset home reads as.
    expect(contentItems(player).some(item => stripColors(item.displayName).includes('Guild Home'))).toBe(true);
    expect(hasLoreFragment(player, ITEM.homeEmpty)).toBe(true);

    await platformAt(guilds, HOME.x, HOME.z);
    const home = await teleportAndSettle(player, HOME.x, 66, HOME.z);
    await guilds.run(player, '/guild sethome');
    await expect(player).toHaveReceivedMessage(MSG.sethomeSuccess);

    await openGui(player, '/guild info', GUI.info);
    expect(hasLoreFragment(player, ITEM.homeEmpty)).toBe(false);
    // The lore carries the position, not just "somewhere". Compared numerically, because the bot
    // settles wherever the ground is and the plugin renders the coordinate in its own format.
    const shown = loreNumbers(player, 'Home:');
    for (const [axis, value] of [['x', home.x], ['y', home.y], ['z', home.z]] as const) {
        // The runner's expect takes no message argument, so the axis goes in the compared value.
        const match = shown.find(n => Math.abs(n - value) <= 1);
        if (match === undefined) {
            throw new Error(`the home's ${axis} should be about ${value}; the lore showed ${shown}`);
        }
    }

    await platformAt(guilds, ELSEWHERE.x, ELSEWHERE.z);
    await teleportAndSettle(player, ELSEWHERE.x, 66, ELSEWHERE.z);
    await settleStrictly(player);

    // guis.guild-info.home-teleport is enabled in the staged config, so clicking the home button
    // goes through the same code path as /guild home.
    const clicking = player.getMessageBufferIndex();
    const handle = await openGui(player, '/guild info', GUI.info);
    // No second settle here: if it ever re-teleports the bot, the teleport closes the
    // inventory the locator is about to click in.
    await handle.locator(item => stripColors(item.displayName).includes('Guild Home')).click({ timeout: 10_000 });

    // The default group carries guilds.warmup.bypass, and the GUI home button honours it just
    // like /guild home, so there is no warmup wait and no warmup message.
    await expectReceived(player, MSG.homeTeleported, clicking);
    await expect(player).toBeNear(home.x, home.y, home.z, { tolerance: 1.5, timeout: 15_000 });
    await expectNeverSeen(player, MSG.homeWarmup, clicking);
});

test('a player in no guild cannot use the home commands', async ({ createPlayer, guilds }) => {
    const stranger = await createPlayer({ username: guilds.playerName() });

    await commandWithout(stranger, guilds, '/guild sethome', MSG.noGuild, MSG.sethomeSuccess);
    await commandWithout(stranger, guilds, '/guild home', MSG.noGuild, MSG.homeTeleported);
    await commandWithout(stranger, guilds, '/guild delhome', MSG.noGuild, MSG.sethomeDeleted);
});

test('the home cooldown is per player, not per guild', async ({ player, createPlayer, guilds }) => {
    const mine = await guilds.createGuild(player);
    await guilds.setBank(mine, SETHOME_COST);

    const home = await teleportAndSettle(player, HOME.x, HOME.y, HOME.z);
    await guilds.run(player, '/guild sethome');
    await expect(player).toHaveReceivedMessage(MSG.sethomeSuccess);

    // A second sethome is refused on cooldown …
    const refused = player.getMessageBufferIndex();
    await guilds.run(player, '/guild sethome');
    expect(await expectEither(player, refused, MSG.sethomeCooldown, MSG.sethomeSuccess)).toBe('expected');

    // … but the cooldown is keyed by player, so another bot's guild is unaffected.
    const other = await createPlayer({ username: guilds.playerName() });
    const theirs = await guilds.createGuild(other);
    await guilds.setBank(theirs, SETHOME_COST, other);

    await other.teleport(ELSEWHERE.x, ELSEWHERE.y, ELSEWHERE.z);
    const setting = other.getMessageBufferIndex();
    await guilds.run(other, '/guild sethome');
    await expectReceived(other, MSG.sethomeSuccess, setting);

    await expectNeverSeen(other, MSG.sethomeCooldown);
});

/**
 * Warmup scenarios. Warmup is enabled in the staged config, but the default group carries
 * guilds.warmup.bypass, so only an actor whose bypass is revoked here actually waits. The
 * revocation is witnessed through an unrelated admin node (the teardown idiom in fixtures),
 * never by probing /guild home: a failed probe would teleport immediately and burn the
 * 15s home cooldown, closing the very window under test.
 */
async function stripWarmupBypass(guilds: any, actor: any, guild: string): Promise<void> {
    await guilds.revoke(actor, 'guilds.warmup.bypass');
    await guilds.grant(actor, 'guilds.command.admin');
    await guilds.awaitEffect(actor, `/guild admin motd ${guild}`, MSG.motdNotSet);
    await guilds.revoke(actor, 'guilds.command.admin');
}

/**
 * Waits until the bot is genuinely stationary in 3D. teleportAndSettle tolerates slow drift
 * (0.1 block per poll), which can still carry a bot over the 1-block warmup threshold during
 * a 5s window, so warmup scenarios settle strictly first.
 */
async function settleStrictly(player: any): Promise<void> {
    // Windowed total displacement, not per-poll deltas: on a slow runner movement packets
    // arrive in bursts, and a per-poll threshold resets forever even though the bot is at
    // rest. Two seconds inside 0.1 block also bounds drift over the 5s warmup well below
    // the plugin's 1-block cancellation threshold. Never re-teleport while waiting: terrain
    // at a fixed coordinate varies with the world seed, and a bot sliding to flat ground or
    // sinking to a floor needs uninterrupted time to come to rest wherever it landed.
    const deadline = Date.now() + 60_000;
    while (Date.now() < deadline) {
        const startPos = player.bot.entity.position.clone();
        await sleep(2_000);
        if (player.bot.entity.position.distanceTo(startPos) < 0.1) return;
    }
    throw new Error(`${player.username} never came to rest for the warmup scenario`);
}

async function warmupActor(player: any, createPlayer: any, guilds: any) {
    const guild = await guilds.createGuild(player);
    await guilds.setBank(guild, SETHOME_COST);
    await platformAt(guilds, HOME.x, HOME.z);
    const home = await teleportAndSettle(player, HOME.x, 66, HOME.z);
    await guilds.run(player, '/guild sethome');
    await expect(player).toHaveReceivedMessage(MSG.sethomeSuccess);

    const member = await createPlayer({ username: guilds.playerName() });
    await guilds.addMember(player, member, guild);
    // Dry platforms with cleared headroom at both spots: terrain varies with the world seed,
    // and a bot easing downhill, bobbing in water or suffocating in leaves can never pass a
    // strict stillness check, let alone stay inside the 1-block warmup threshold for 5s.
    await platformAt(guilds, ELSEWHERE.x, ELSEWHERE.z);
    const away = await teleportAndSettle(member, ELSEWHERE.x, 66, ELSEWHERE.z);
    await stripWarmupBypass(guilds, member, guild);
    await settleStrictly(member);
    return { guild, member, home, away };
}

function distanceFrom(player: any, x: number, y: number, z: number): number {
    const p = player.bot.entity.position;
    return Math.hypot(p.x - x, p.y - y, p.z - z);
}

test('a warmup teleport completes when nothing interrupts it', async ({ player, createPlayer, guilds }) => {
    const { member, home } = await warmupActor(player, createPlayer, guilds);
    try {
        const going = member.getMessageBufferIndex();
        await settleStrictly(member);
        await guilds.run(member, '/guild home');
        await expectReceived(member, MSG.homeWarmup, going);
        await expectReceived(member, MSG.homeTeleported, going, 15_000);
        await expect(member).toBeNear(home.x, home.y, home.z, { tolerance: 1.5, timeout: 15_000 });
    } finally {
        await guilds.grant(member, 'guilds.warmup.bypass');
    }
});

test('moving during warmup cancels the teleport', async ({ player, createPlayer, guilds }) => {
    const { member, home, away } = await warmupActor(player, createPlayer, guilds);
    try {
        const going = member.getMessageBufferIndex();
        await settleStrictly(member);
        await guilds.run(member, '/guild home');
        await expectReceived(member, MSG.homeWarmup, going);

        await member.teleport(away.x + 20, away.y, away.z);
        await expectReceived(member, MSG.homeCancelled, going, 15_000);
        expect(distanceFrom(member, home.x, home.y, home.z)).toBeGreaterThan(10);
    } finally {
        await guilds.grant(member, 'guilds.warmup.bypass');
    }
});

test('changing world during warmup cancels instead of throwing', async ({ player, createPlayer, guilds }) => {
    const { member, home } = await warmupActor(player, createPlayer, guilds);
    try {
        const going = member.getMessageBufferIndex();
        await settleStrictly(member);
        await guilds.run(member, '/guild home');
        await expectReceived(member, MSG.homeWarmup, going);

        await guilds.console(`execute as ${member.username} in minecraft:the_nether run minecraft:tp @s 0 90 0`);
        await expectReceived(member, MSG.homeCancelled, going, 15_000);
        expect(distanceFrom(member, home.x, home.y, home.z)).toBeGreaterThan(10);
    } finally {
        await guilds.grant(member, 'guilds.warmup.bypass');
    }
});

test('being kicked during warmup cancels the teleport', async ({ player, createPlayer, guilds }) => {
    const { member, home } = await warmupActor(player, createPlayer, guilds);
    try {
        const going = member.getMessageBufferIndex();
        await settleStrictly(member);
        await guilds.run(member, '/guild home');
        await expectReceived(member, MSG.homeWarmup, going);

        await guilds.run(player, `/guild kick ${member.username}`);
        await expectReceived(member, MSG.homeCancelled, going, 15_000);
        expect(distanceFrom(member, home.x, home.y, home.z)).toBeGreaterThan(10);
    } finally {
        await guilds.grant(member, 'guilds.warmup.bypass');
    }
});

test('deleting the home during warmup reports that no home is set', async ({ player, createPlayer, guilds }) => {
    const { member, home } = await warmupActor(player, createPlayer, guilds);
    try {
        const going = member.getMessageBufferIndex();
        await settleStrictly(member);
        await guilds.run(member, '/guild home');
        await expectReceived(member, MSG.homeWarmup, going);

        const deleting = player.getMessageBufferIndex();
        await guilds.run(player, '/guild delhome');
        await expectReceived(player, MSG.sethomeDeleted, deleting);

        await expectReceived(member, MSG.homeNoHomeSet, going, 15_000);
        expect(distanceFrom(member, home.x, home.y, home.z)).toBeGreaterThan(10);
    } finally {
        await guilds.grant(member, 'guilds.warmup.bypass');
    }
});

test('the GUI home button still warms up for a player without the bypass', async ({ player, createPlayer, guilds }) => {
    const { member, home } = await warmupActor(player, createPlayer, guilds);
    try {
        const going = member.getMessageBufferIndex();
        await settleStrictly(member);
        const handle = await openGui(member, '/guild info', GUI.info);
        await handle.locator(item => stripColors(item.displayName).includes('Guild Home')).click({ timeout: 10_000 });
        await expectReceived(member, MSG.homeWarmup, going);
        await expectReceived(member, MSG.homeTeleported, going, 15_000);
        await expect(member).toBeNear(home.x, home.y, home.z, { tolerance: 1.5, timeout: 15_000 });
    } finally {
        await guilds.grant(member, 'guilds.warmup.bypass');
    }
});

test('disconnecting during warmup does not teleport after reconnecting past the window', async ({ player, createPlayer, guilds }) => {
    const { member, home } = await warmupActor(player, createPlayer, guilds);
    try {
        const going = member.getMessageBufferIndex();
        await settleStrictly(member);
        await guilds.run(member, '/guild home');
        await expectReceived(member, MSG.homeWarmup, going);

        await guilds.console(`kick ${member.username}`);
        await sleep(7_000);

        await member.rejoin({ clearMessages: false });
        await sleep(1_000);
        expect(distanceFrom(member, home.x, home.y, home.z)).toBeGreaterThan(10);
        await sleep(1_500);
        const seen = member.messageBuffer.slice(going).map(stripColors).join('\n');
        expect(seen).not.toContain(MSG.homeTeleported);
        expect(seen).not.toContain(MSG.homeCancelled);
    } finally {
        await guilds.grant(member, 'guilds.warmup.bypass');
    }
});
