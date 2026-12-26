import { afterEach, describe, expect, it } from 'vitest';
import { mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { AttachedHistoryChangedError, validateAttachedHistory } from './attachedHistory';

const homes: string[] = [];
afterEach(async () => { await Promise.all(homes.splice(0).map(home => rm(home, { recursive: true, force: true }))); });
async function checkpoint() {
    const home = await mkdtemp(join(tmpdir(), 'hapi-attached-history-')); homes.push(home);
    return join(home, 'checkpoints', 'history.json');
}
const turn = (id: string, text = id, status = 'completed') => ({ id, status, items: [{ id, type: 'agentMessage', text }] });

describe('attached completed-history checkpoint', () => {
    it('accepts appends and changing in-progress items, sealing terminal content privately', async () => {
        const file = await checkpoint();
        await validateAttachedHistory(file, { turns: [turn('a'), turn('b', 'partial', 'inProgress')] });
        await validateAttachedHistory(file, { turns: [turn('a'), turn('b', 'more', 'inProgress')] });
        expect(JSON.parse(await readFile(file, 'utf8'))).toEqual([expect.objectContaining({ id: 'a', hash: expect.any(String) }), { id: 'b', hash: null }]);
        await validateAttachedHistory(file, { turns: [turn('a'), turn('b'), turn('c', 'stopped', 'interrupted')] });
        expect(JSON.parse(await readFile(file, 'utf8'))).toHaveLength(3);
        expect((await stat(file)).mode & 0o777).toBe(0o600);
    });
    it('does not forget a turn observed before detaching midway through generation', async () => {
        const file = await checkpoint();
        await validateAttachedHistory(file, { turns: [turn('a'), turn('b', 'partial', 'inProgress')] });
        await expect(validateAttachedHistory(file, { turns: [turn('a')] })).rejects.toBeInstanceOf(AttachedHistoryChangedError);
    });
    it.each(['truncate', 'rewrite', 'reorder', 'replace'] as const)('refuses %s, including mutations missed while detached', async kind => {
        const file = await checkpoint();
        await validateAttachedHistory(file, { turns: [turn('a'), turn('b')] });
        const turns = { truncate: [turn('a')], rewrite: [turn('a', 'edited'), turn('b')],
            reorder: [turn('b'), turn('a')], replace: [turn('a'), turn('new')] }[kind];
        await expect(validateAttachedHistory(file, { turns })).rejects.toBeInstanceOf(AttachedHistoryChangedError);
        expect(JSON.parse(await readFile(file, 'utf8'))).toHaveLength(2);
    });
    it('fails closed on malformed native history and corrupt checkpoint files', async () => {
        const file = await checkpoint();
        await expect(validateAttachedHistory(file, {})).rejects.toThrow('verify');
        await expect(validateAttachedHistory(file, { turns: [{ id: 'a', status: 'completed' }] })).rejects.toThrow('verify');
        await expect(validateAttachedHistory(file, { turns: [turn('a'), turn('a')] })).rejects.toThrow('Ambiguous');
        await validateAttachedHistory(file, { turns: [turn('a')] });
        await writeFile(file, '{');
        await expect(validateAttachedHistory(file, { turns: [turn('a')] })).rejects.toThrow();
        expect(await readFile(file, 'utf8')).toBe('{');
    });
});

describe('late unified exec results', () => {
    const original = { ...turn('t'), startedAt: 100, completedAt: 110 };
    const late = { type: 'commandExecution', id: 'exec-1', source: 'unifiedExecStartup',
        startedAtMs: 105000, completedAtMs: 405000, status: 'completed', exitCode: 0 };
    const append = (...items: unknown[]) => ({ ...original, items: [...original.items, ...items] });

    it.each(['completed', 'interrupted'] as const)('accepts late results on %s and immediately seals them', async status => {
        const file = await checkpoint();
        await validateAttachedHistory(file, { turns: [{ ...original, status }, turn('next')] });
        const updated = { ...append(late, { ...late, id: 'exec-2', status: 'failed', exitCode: 143 }), status };
        await validateAttachedHistory(file, { turns: [updated, turn('next')] });
        await expect(validateAttachedHistory(file, { turns: [original, turn('next')] })).rejects.toBeInstanceOf(AttachedHistoryChangedError);
    });

    it('upgrades an existing checkpoint only when its exact prefix matches', async () => {
        const file = await checkpoint();
        await validateAttachedHistory(file, { turns: [original] });
        const [stored] = JSON.parse(await readFile(file, 'utf8'));
        delete stored.count;
        await writeFile(file, JSON.stringify([stored]));
        await expect(validateAttachedHistory(file, { turns: [{ ...original, items: [turn('t', 'edited').items[0], late] }] }))
            .rejects.toBeInstanceOf(AttachedHistoryChangedError);
        await validateAttachedHistory(file, { turns: [append(late)] });
        expect(JSON.parse(await readFile(file, 'utf8'))[0].count).toBe(2);
    });

    it.each([{ type: 'agentMessage' }, { source: 'agent' }, { status: 'inProgress' }, { id: 't' },
        { startedAtMs: 99000 }, { startedAtMs: 120000 }, { completedAtMs: 106000 }])('rejects unrelated append %j', async change => {
        const file = await checkpoint();
        await validateAttachedHistory(file, { turns: [original] });
        await expect(validateAttachedHistory(file, { turns: [append({ ...late, ...change })] }))
            .rejects.toBeInstanceOf(AttachedHistoryChangedError);
    });
});

it('preserves a sealed prefix when an older turn temporarily reports inProgress', async () => {
    const file = await checkpoint();
    const sealed = [turn('old'), turn('recent')];
    await validateAttachedHistory(file, { turns: sealed });
    const active = turn('new', 'prompt', 'inProgress');
    const transient = [turn('old', 'old', 'inProgress'), sealed[1], active];
    await validateAttachedHistory(file, { turns: transient });
    const snapshot = JSON.parse(await readFile(file, 'utf8'));
    expect(snapshot[0].hash).toBeTruthy();
    expect(snapshot[2].hash).toBeNull();
    await expect(validateAttachedHistory(file, { turns: [turn('old', 'rewrite', 'inProgress'), sealed[1], active] }))
        .rejects.toBeInstanceOf(AttachedHistoryChangedError);
    await validateAttachedHistory(file, { turns: [...sealed, turn('new', 'prompt')] });
});

it('extends only a sealed matching prefix with a verified overlap', async () => {
    const file = await checkpoint();
    await validateAttachedHistory(file, { turns: [turn('a'), turn('b')] });
    await validateAttachedHistory(file, { turns: [turn('b'), turn('c')] }, ['a']);
    await expect(validateAttachedHistory(file, { turns: [turn('b', 'edit'), turn('c')] }, ['a']))
        .rejects.toBeInstanceOf(AttachedHistoryChangedError);
    await expect(validateAttachedHistory(file, { turns: [turn('c')] }, ['z','b']))
        .rejects.toBeInstanceOf(AttachedHistoryChangedError);
    await expect(validateAttachedHistory(file, { turns: [turn('d')] }, ['a','b','c']))
        .rejects.toBeInstanceOf(AttachedHistoryChangedError);
    await validateAttachedHistory(file, { turns: [turn('a'), turn('b'), turn('c')] });
});
