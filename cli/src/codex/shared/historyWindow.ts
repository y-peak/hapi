import type { CodexAppServerClient } from '../codexAppServerClient';
import { record, string } from './gateway';

function signature(turn: unknown): string {
    const item = record(turn);
    return JSON.stringify([item.id, item.status, item.startedAt, item.completedAt]);
}

/**
 * Only for a live, uninterrupted native subscription. Keep no transcript.
 * Rewrites, missing overlap and pagination gaps require a full checkpoint.
 * Mutations and reconnects always take the full path.
 */
export class HistoryWindow {
    private known: { id: string; signature: string }[] = [];
    private partialReads = 0;

    remember(turns: unknown[], prefix: readonly string[] = []): void {
        this.known = this.known.slice(0, prefix.length).concat(turns.map(turn => ({
            id: string(record(turn).id) ?? '', signature: signature(turn)
        })));
        this.partialReads = prefix.length ? this.partialReads + 1 : 0;
    }

    async tail(client: Pick<CodexAppServerClient, 'request'>, threadId: string) {
        if (this.known.length < 5 || this.partialReads >= 12) return;
        // Check every turn identity cheaply, including time bounds, then fetch
        // full items only for the previous two turns and the new live turn.
        const observed: unknown[] = [];
        let cursor: string | undefined;
        const seen = new Set<string>();
        do {
            const page = record(await client.request('thread/turns/list', {
                threadId, cursor, sortDirection: 'asc', itemsView: 'notLoaded', limit: 100
            }));
            if (!Array.isArray(page.data)) return;
            observed.push(...page.data);
            if (observed.length > this.known.length + 1) return;
            cursor = string(page.nextCursor);
            if (cursor && (!page.data.length || seen.has(cursor))) return;
            if (cursor) seen.add(cursor);
        } while (cursor);
        const start = this.known.length - 2;
        if (this.known.some((previous, index) => !previous.id || previous.id !== record(observed[index]).id
            || (index < start && previous.signature !== signature(observed[index])))) return;
        const page = record(await client.request('thread/turns/list', {
            threadId, sortDirection: 'desc', itemsView: 'full', limit: observed.length - start
        }));
        if (!Array.isArray(page.data)) return;
        const turns = [...page.data].reverse();
        if (turns.length !== observed.length - start ||
            turns.some((turn, i) => signature(turn) !== signature(observed[start + i]))) return;
        return { turns, prefix: this.known.slice(0, start).map(t => t.id) };
    }
}
