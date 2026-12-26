import { appendFileSync, existsSync, renameSync, statSync } from 'node:fs';
import { join } from 'node:path';

const stages = new Set(['connected', 'received', 'queued', 'invoked', 'history', 'tail', 'disconnected', 'unavailable']);

/** Private attachment diagnostics. No user-supplied values, paths or error messages. */
export class BridgeLog {
    private readonly file: string;
    constructor(directory: string, private readonly limit = 2 * 1024 * 1024) {
        this.file = join(directory, 'peak-bridge.log');
    }

    append(message: string, args: unknown[]): void {
        const stage = message.startsWith('[Peak] ') ? message.slice(7) : '';
        const error = args.find(e => e instanceof Error);
        if (!stages.has(stage) && !error) return;
        const kind = error instanceof TypeError ? 'type-error' : error instanceof SyntaxError ? 'parse-error' : 'error';
        const elapsed = typeof args[0] === 'number' && Number.isFinite(args[0]) ? ' ' + Math.round(args[0]) + 'ms' : '';
        const line = new Date().toISOString() + ' ' + (stages.has(stage) ? stage : kind) + elapsed + '\n';
        try {
            if (existsSync(this.file) && statSync(this.file).size + Buffer.byteLength(line) > this.limit) {
                if (existsSync(this.file + '.1')) renameSync(this.file + '.1', this.file + '.2');
                renameSync(this.file, this.file + '.1');
            }
            appendFileSync(this.file, line, { mode: 0o600 });
        } catch { /* Diagnostics must never interrupt the session. */ }
    }
}
