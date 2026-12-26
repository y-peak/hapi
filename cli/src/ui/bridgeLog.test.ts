import { mkdtempSync, readFileSync, readdirSync, rmSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, it } from 'vitest';
import { BridgeLog } from './bridgeLog';

it('rotates one view by size and stores only fixed stages, elapsed time and error category', () => {
    const dir = mkdtempSync(join(tmpdir(), 'peak-private-log-'));
    try {
        const log = new BridgeLog(dir, 180);
        for (let i = 0; i < 80; i++) {
            log.append('[Peak] history', [13, 'private body']);
            log.append('[Peak] forged text', ['attachment']);
            log.append('failure: /private/file', [new Error('private body')]);
        }
        expect(readdirSync(dir)).toHaveLength(3);
        for (const file of readdirSync(dir)) {
            const path = join(dir, file);
            expect(statSync(path).size).toBeLessThanOrEqual(180);
            expect(statSync(path).mode & 0o777).toBe(0o600);
            const text = readFileSync(path, 'utf8');
            expect(text).toContain('history');
            expect(text).toContain('13ms');
            expect(text).not.toMatch(/private|attachment|forged/);
        }
    } finally { rmSync(dir, { recursive: true, force: true }); }
});
