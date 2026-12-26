import { mkdir, readFile, rename, writeFile } from 'node:fs/promises';
import { dirname } from 'node:path';
import { randomUUID } from 'node:crypto';

/** Diagnostic evidence only. Never submit, acknowledge consumption or store message bodies here. */
export class DeliveryReceipts {
    private pending = Promise.resolve();
    private readonly ids = new Set<string>();
    private loaded = false;
    constructor(private readonly path: string) {}

    record(id: string): void {
        if (!/^[a-zA-Z0-9_.:-]{1,160}$/.test(id)) return;
        this.pending = this.pending.then(async () => {
            if (!this.loaded) {
                await mkdir(dirname(this.path), { recursive: true, mode: 0o700 });
                try {
                    const recent: unknown = JSON.parse(await readFile(this.path, 'utf8'));
                    if (Array.isArray(recent)) {
                        for (const key of recent.slice(-64)) if (typeof key === 'string') this.ids.add(key);
                    }
                } catch { /* A missing/corrupt diagnostic file cannot block native writes. */ }
                this.loaded = true;
            }
            this.ids.delete(id);
            this.ids.add(id);
            if (this.ids.size > 64) this.ids.delete(this.ids.values().next().value!);
            const tmp = this.path + '.' + randomUUID() + '.tmp';
            await writeFile(tmp, JSON.stringify([...this.ids]), { mode: 0o600 });
            await rename(tmp, this.path);
        }).catch(() => { /* A missing receipt stays unconfirmed on the phone. */ });
    }

    flush(): Promise<void> { return this.pending; }
}
