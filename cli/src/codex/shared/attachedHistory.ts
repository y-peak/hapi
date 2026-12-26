import { createHash, randomUUID } from 'node:crypto';
import { mkdir, readFile, rename, writeFile } from 'node:fs/promises';
import { dirname } from 'node:path';
import { z } from 'zod';
import { record, string } from './gateway';

const SnapshotSchema = z.array(z.object({ id: z.string(), hash: z.string().nullable(), count: z.number().int().nonnegative().optional() }));
export class AttachedHistoryChangedError extends Error {
    constructor() { super('Native history changed outside HAPI; use hapi attach --new-view for a fresh projection'); }
}

function digest(items: unknown[]): string {
    return createHash('sha256').update(JSON.stringify(items)).digest('hex');
}

// Unified exec can finish after its owning turn, including an interrupted turn.
// Only allow terminal results appended to an exactly unchanged sealed prefix.
// Old checkpoints have no count: accept a single late result for that first read.
function lateResults(turn: Record<string, unknown>, previous: { hash: string | null; count?: number }): boolean {
    const items = turn.items as unknown[];
    const count = previous.count ?? items.length - 1;
    const start = turn.startedAt;
    const end = turn.completedAt;
    if (turn.status === 'inProgress' || typeof start !== 'number' || typeof end !== 'number'
        || end < start || count < 1 || count >= items.length) return false;
    const prefix = items.slice(0, count);
    if (digest(prefix) !== previous.hash) return false;
    const ids = new Set(prefix.map(item => record(item).id));
    for (const raw of items.slice(count)) {
        const item = record(raw);
        const id = string(item.id);
        if (item.type !== 'commandExecution' || item.source !== 'unifiedExecStartup'
            || !id || ids.has(id) || !['completed', 'failed'].includes(String(item.status))
            || typeof item.startedAtMs !== 'number' || typeof item.completedAtMs !== 'number'
            || item.startedAtMs < start * 1000 || item.startedAtMs >= (end + 1) * 1000
            || item.completedAtMs < end * 1000 || item.completedAtMs < item.startedAtMs) return false;
        ids.add(id);
    }
    return true;
}

/** Durable observed-prefix guard, including rewrites missed while detached. */
export async function validateAttachedHistory(file: string, thread: unknown, prefix: readonly string[] = []): Promise<void> {
    const turns = record(thread).turns;
    if (!Array.isArray(turns)) throw new Error('Cannot verify attached native history');
    const tail = turns.map(record).map((turn, index) => {
        const id = string(turn.id);
        if (!id || !Array.isArray(turn.items) || !['completed', 'interrupted', 'failed', 'inProgress'].includes(String(turn.status))) {
            throw new Error('Cannot verify native turn');
        }
        // Active items may legitimately change. Fence their turn identity now,
        // and seal their content once terminal, rather than forgetting them
        // when the worker detaches midway through generation.
        // Codex can transiently label an older, interrupted turn inProgress
        // when a new turn starts. Only the tail can still grow. Keep checking
        // the exact item digest for every superseded turn.
        return index === turns.length - 1 && turn.status === 'inProgress' ? { id, hash: null } : { id, hash: digest(turn.items), count: turn.items.length };
    });
    let previous: z.infer<typeof SnapshotSchema> = [];
    try { previous = SnapshotSchema.parse(JSON.parse(await readFile(file, 'utf8'))); }
    catch (error) { if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error; }
    // Only an already sealed prefix of this exact view may be elided. Verify a
    // non-empty overlap and all new items against the durable checkpoint.
    if (prefix.length && (prefix.length >= previous.length ||
        prefix.some((id, i) => previous[i]?.id !== id || previous[i]?.hash === null))) {
        throw new AttachedHistoryChangedError();
    }
    const current = [...previous.slice(0, prefix.length), ...tail];
    if (new Set(current.map(turn => turn.id)).size !== current.length) throw new Error('Ambiguous native turn IDs');
    if (previous.some((turn, index) => current[index]?.id !== turn.id ||
        (turn.hash !== null && current[index]?.hash !== turn.hash && !lateResults(record(turns[index - prefix.length]), turn)))) {
        throw new AttachedHistoryChangedError();
    }
    if (previous.length && JSON.stringify(previous) === JSON.stringify(current)) return;
    await mkdir(dirname(file), { recursive: true, mode: 0o700 });
    const temporary = `${file}.${randomUUID()}.tmp`;
    await writeFile(temporary, JSON.stringify(current), { mode: 0o600 });
    await rename(temporary, file);
}
