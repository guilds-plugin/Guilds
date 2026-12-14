import { expect, test } from '@plugwright/runner';
import { registerTeardownGuard } from '../plugins/support/teardown.js';

// Fails this file's tests on a leaked guild: the runner only logs cleanup-finalizer errors,
// so the guard throws the recorded failure from a spec-level afterEach instead.
registerTeardownGuard();
import { commandWithout, expectReceived } from '../plugins/support/assertions.js';
import { CREATION_COST, STARTING_BALANCE } from '../plugins/support/fixtures.js';
import { MSG } from '../plugins/support/expected.js';
import { guildList } from '../plugins/support/state.js';
import { received, says, sleep, stripColors, waitUntil } from '../plugins/support/text.js';

/**
 * Guild lifecycle: creating a guild, the confirmation prompt that gates it, every input rule that
 * refuses one, renaming, deleting, and the commands that report on a guild afterwards.
 *
 * Each test starts from an unprompted bot with a fresh balance, so nothing here depends on the
 * order the file's tests run in.
 */

test('creates a guild, charges for it, and shows it in the guild list', async ({ player, guilds }) => {
    const name = guilds.guildName('made');

    await guilds.fund(player, STARTING_BALANCE);
    await guilds.run(player, `/guild create ${name} Made`);
    await expect(player).toHaveReceivedMessage(MSG.createWarning);

    // Nothing exists until the prompt is answered.
    await expect(player).not.toHaveReceivedMessage(MSG.created(name));

    await guilds.confirm(player);
    await expect(player).toHaveReceivedMessage(MSG.created(name));

    expect(await guilds.balanceOf(player)).toBe(STARTING_BALANCE - CREATION_COST);

    const listed = await guildList(player);
    const entry = listed.find(guild => guild.name === name);
    expect(entry).toBeDefined();
    expect(entry!.master).toBe(player.username);
    expect(entry!.memberCount).toBe(1);
    expect(entry!.tier).toBe(1);
    expect(entry!.status).toBe('Private');
});

test('cancelling the prompt leaves no guild and no charge', async ({ player, guilds }) => {
    const name = guilds.guildName('cancel');

    await guilds.fund(player, STARTING_BALANCE);
    await guilds.run(player, `/guild create ${name} Cancel`);
    await expect(player).toHaveReceivedMessage(MSG.createWarning);

    await guilds.cancel(player);
    await expect(player).toHaveReceivedMessage(MSG.createCancelled);

    expect(await guilds.balanceOf(player)).toBe(STARTING_BALANCE);
    expect((await guildList(player)).some(guild => guild.name === name)).toBe(false);
});

test('rejects a guild name that breaks the configured requirements', async ({ player, guilds }) => {
    await guilds.fund(player, STARTING_BALANCE);

    // guild.requirements.name is "[a-zA-Z0-9&]{1,64}", so the hyphen is the offending character.
    await commandWithout(
        player,
        guilds,
        '/guild create not-a-valid-name Bad',
        MSG.nameRequirements,
        MSG.created('not-a-valid-name'),
    );
});

test('rejects a name too long to serve as its own prefix', async ({ player, guilds }) => {
    await guilds.fund(player, STARTING_BALANCE);

    // guild.requirements.prefix allows 20 characters; with no prefix given, the name is measured
    // against the prefix rule too, which produces its own message.
    const tooLong = 'E2E' + 'x'.repeat(25);
    await commandWithout(player, guilds, `/guild create ${tooLong}`, MSG.nameTooLong, MSG.created(tooLong));
});

test('rejects an explicit prefix that breaks the prefix requirements', async ({ player, guilds }) => {
    await guilds.fund(player, STARTING_BALANCE);

    const name = guilds.guildName('pfx');
    const badPrefix = 'p'.repeat(21);
    await commandWithout(player, guilds, `/guild create ${name} ${badPrefix}`, MSG.prefixTooLong, MSG.created(name));
});

/*
 * Guilds bug, kept as a reproducer rather than a fix — see docs/e2e-testing.md.
 *
 * `GuildHandler.blacklistCheck` compares the arguments the wrong way round. With the shipped
 * `guild.blacklist.case-sensitive: true` it asks whether a blacklisted *word* contains the
 * proposed *name*, so a name that is a substring of "crap" is refused while a name that merely
 * contains "crap" sails through — the opposite of what the config comment asks for. Both halves
 * are pinned below so the behaviour cannot change unnoticed; these are the expectations to correct
 * when the comparison is fixed.
 */
test('rejects a guild name that is a substring of a blacklisted word', async ({ player, guilds }) => {
    await guilds.fund(player, STARTING_BALANCE);

    // "crap" is one of the shipped blacklisted words, and it contains "cr".
    await commandWithout(player, guilds, '/guild create cr', MSG.blacklist, MSG.created('cr'));
});

test('accepts a guild name that contains a blacklisted word', async ({ player, guilds }) => {
    const name = 'crapguild';

    await guilds.fund(player, STARTING_BALANCE);
    await guilds.run(player, `/guild create ${name} Crappy`);
    await expect(player).toHaveReceivedMessage(MSG.createWarning);
    await guilds.confirm(player);
    await expect(player).toHaveReceivedMessage(MSG.created(name));

    expect((await guildList(player)).some(guild => guild.name === name)).toBe(true);
});

test('rejects a guild name another guild already holds', async ({ player, createPlayer, guilds }) => {
    const name = await guilds.createGuild(player);
    const other = await createPlayer({ username: guilds.playerName() });
    await guilds.fund(other, STARTING_BALANCE);

    await commandWithout(other, guilds, `/guild create ${name} Other`, MSG.nameTaken, MSG.created(name));
});

test('rejects creation when the player cannot afford it', async ({ player, guilds }) => {
    const name = guilds.guildName('poor');

    await guilds.fund(player, CREATION_COST - 1);
    await commandWithout(player, guilds, `/guild create ${name} Poor`, MSG.notEnoughMoney, MSG.created(name));

    expect(await guilds.balanceOf(player)).toBe(CREATION_COST - 1);
});

test('rejects creation while the player is already in a guild', async ({ player, guilds }) => {
    await guilds.createGuild(player);
    const second = guilds.guildName('second');

    await commandWithout(player, guilds, `/guild create ${second} Sec`, MSG.alreadyInGuild, MSG.created(second));
});

test('renames a guild', async ({ player, guilds }) => {
    const original = await guilds.createGuild(player);
    const renamed = guilds.guildName('new');

    await guilds.run(player, `/guild rename ${renamed}`);
    await expect(player).toHaveReceivedMessage(MSG.renamed(renamed));

    const listed = await guildList(player);
    expect(listed.some(guild => guild.name === renamed)).toBe(true);
    expect(listed.some(guild => guild.name === original)).toBe(false);
});

test('rejects a rename to a name another guild already holds', async ({ player, createPlayer, guilds }) => {
    const own = await guilds.createGuild(player);
    const other = await createPlayer({ username: guilds.playerName() });
    const taken = await guilds.createGuild(other);

    await commandWithout(player, guilds, `/guild rename ${taken}`, MSG.nameTaken, MSG.renamed(taken));

    const listed = await guildList(player);
    expect(listed.some(guild => guild.name === own)).toBe(true);
    expect(listed.some(guild => guild.name === taken)).toBe(true);
});

test('allows a guild to keep the name it already has', async ({ player, guilds }) => {
    // GuildInputValidator deliberately excludes the guild's own id from the taken-name check, so
    // a rename to the current name is a no-op rather than a conflict with itself.
    const name = await guilds.createGuild(player);

    await guilds.run(player, `/guild rename ${name}`);
    await expect(player).toHaveReceivedMessage(MSG.renamed(name));

    const entry = (await guildList(player)).find(guild => guild.name === name)!;
    expect(entry.master).toBe(player.username);
});

test('deletes a guild once the prompt is confirmed', async ({ player, guilds }) => {
    const name = await guilds.createGuild(player);

    await guilds.run(player, '/guild delete');
    await expect(player).toHaveReceivedMessage(MSG.deleteWarning);
    await guilds.confirm(player);
    await expect(player).toHaveReceivedMessage(MSG.deleteSuccess(name));

    expect((await guildList(player)).some(guild => guild.name === name)).toBe(false);

    // The guild is gone from the player's point of view too, not just from the list.
    await commandWithout(player, guilds, '/guild bank balance', MSG.noGuild, MSG.bankBalance);
});

test('accepting an invite while the guild is deleted leaves no guild and no membership', async ({ player, createPlayer, guilds }) => {
    const guild = await guilds.createGuild(player);
    const target = await createPlayer({ username: guilds.playerName() });
    await guilds.invite(player, target, guild);

    const targetAt = target.getMessageBufferIndex();
    // The accept and the delete race: both packets go out together, the delete needs its
    // confirmation round-trip, and either may be handled first server-side.
    await Promise.all([
        guilds.run(target, `/guild accept ${guild}`),
        (async () => {
            await guilds.run(player, '/guild delete');
            await expect(player).toHaveReceivedMessage(MSG.deleteWarning);
            await guilds.confirm(player);
        })(),
    ]);
    await expect(player).toHaveReceivedMessage(MSG.deleteSuccess(guild), { timeout: 15_000 });

    // Exactly one accept outcome is legible: joined (then deleted with the guild) or refused
    // because the invite died with it. Both-in-one-buffer or neither means the race was lost
    // track of, not merely won by the other side.
    await waitUntil(
        () => {
            const joined = received(target.messageBuffer, says(MSG.acceptSuccess(guild)), targetAt);
            const refused = received(target.messageBuffer, says(MSG.acceptNotInvited), targetAt);
            return joined !== refused ? true : undefined;
        },
        { timeout: 15_000, interval: 50 },
    );

    // Exact final state either way: the guild is gone and the target belongs to no guild — a
    // join that landed first must not survive its guild's deletion.
    expect((await guildList(player)).some(entry => entry.name === guild)).toBe(false);
    const leaving = target.getMessageBufferIndex();
    await guilds.run(target, '/guild leave');
    await expectReceived(target, MSG.noGuild, leaving);
});

test('cancelling the delete prompt keeps the guild', async ({ player, guilds }) => {
    const name = await guilds.createGuild(player);

    await guilds.run(player, '/guild delete');
    await expect(player).toHaveReceivedMessage(MSG.deleteWarning);
    await guilds.cancel(player);
    await expect(player).toHaveReceivedMessage(MSG.deleteCancelled);

    expect((await guildList(player)).some(guild => guild.name === name)).toBe(true);
});

test('toggles the guild between public and private', async ({ player, guilds }) => {
    const name = await guilds.createGuild(player);
    const entry = async () => (await guildList(player)).find(guild => guild.name === name)!;

    expect((await entry()).status).toBe('Private');

    await guilds.run(player, '/guild status');
    await expect(player).toHaveReceivedMessage(MSG.statusChanged('Public'));
    expect((await entry()).status).toBe('Public');

    await guilds.run(player, '/guild status');
    await expect(player).toHaveReceivedMessage(MSG.statusChanged('Private'));
    expect((await entry()).status).toBe('Private');
});

test('changes the guild prefix', async ({ player, guilds }) => {
    const name = await guilds.createGuild(player);

    await guilds.run(player, '/guild prefix Renamed');
    await expect(player).toHaveReceivedMessage(MSG.prefixChanged('Renamed'));

    const entry = (await guildList(player)).find(guild => guild.name === name)!;
    expect(entry.prefix).toBe('Renamed');
});

test('sets, shows and clears the guild MOTD', async ({ player, guilds }) => {
    const name = await guilds.createGuild(player);

    await commandWithout(player, guilds, '/guild motd', MSG.motdNotSet, MSG.motdView());

    await guilds.run(player, '/guild motd set E2E-MOTD');
    await expect(player).toHaveReceivedMessage(MSG.motdSet('E2E-MOTD'));

    await guilds.run(player, '/guild motd');
    await expect(player).toHaveReceivedMessage(MSG.motdView());
    await expect(player).toHaveReceivedMessage('E2E-MOTD');

    await guilds.run(player, '/guild motd remove');
    await expect(player).toHaveReceivedMessage(MSG.motdRemove);
    await commandWithout(player, guilds, '/guild motd', MSG.motdNotSet, 'E2E-MOTD');
});

test('the login MOTD arrives after a rejoin while still in the guild', async ({ player, createPlayer, guilds }) => {
    const name = await guilds.createGuild(player);
    await guilds.run(player, '/guild motd set E2E-LOGIN-MOTD');
    await expect(player).toHaveReceivedMessage(MSG.motdSet('E2E-LOGIN-MOTD'));
    const member = await createPlayer({ username: guilds.playerName() });
    await guilds.addMember(player, member, name);

    const since = member.getMessageBufferIndex();
    await member.rejoin({ clearMessages: false });
    await expect(member).toHaveReceivedMessage(MSG.motdView(), { since, timeout: 15_000 });
    await expect(member).toHaveReceivedMessage('E2E-LOGIN-MOTD', { since, timeout: 15_000 });
});

test('a member kicked before the delayed login MOTD lands does not receive it', async ({ player, createPlayer, guilds }) => {
    const name = await guilds.createGuild(player);
    await guilds.run(player, '/guild motd set E2E-LOGIN-MOTD');
    await expect(player).toHaveReceivedMessage(MSG.motdSet('E2E-LOGIN-MOTD'));
    const member = await createPlayer({ username: guilds.playerName() });
    await guilds.addMember(player, member, name);

    const since = member.getMessageBufferIndex();
    await member.rejoin({ clearMessages: false });
    await guilds.run(player, `/guild kick ${member.username}`);
    await expect(player).toHaveReceivedMessage(MSG.kickSuccess(member.username));

    // Past the 100-tick delivery delay, with the buffer preserved across the rejoin.
    await sleep(6_500);
    const seen = member.messageBuffer.slice(since).map(stripColors).join('\n');
    expect(seen).not.toContain('E2E-LOGIN-MOTD');
});

test('reports guild membership through the guild list and rejects guild-scoped commands elsewhere', async ({
    player,
    createPlayer,
    guilds,
}) => {
    const name = await guilds.createGuild(player);

    // The list GUI is what a player can read: the guild exists, and this bot is its master.
    const entry = (await guildList(player)).find(guild => guild.name === name)!;
    expect(entry.master).toBe(player.username);
    expect(entry.memberCount).toBe(1);

    // A bot outside any guild has no pending invitations ...
    const outsider = await createPlayer({ username: guilds.playerName() });
    await commandWithout(outsider, guilds, '/guild check', MSG.noPendingInvites, name);

    // ... and cannot run a command that needs a guild.
    await commandWithout(outsider, guilds, '/guild bank balance', MSG.noGuild, MSG.bankBalance);
});
