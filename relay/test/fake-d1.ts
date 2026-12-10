// A tiny D1-compatible adapter over node:sqlite (Node >= 23.6) for tests. Implements only what src/ uses:
// prepare().bind().first()/all()/run() and batch(). Applies every file in migrations/ like `wrangler d1 migrations apply`.

import { DatabaseSync, type SQLInputValue } from "node:sqlite";
import { readdirSync, readFileSync } from "node:fs";

class FakeStatement {
  private readonly db: DatabaseSync;
  private readonly sql: string;
  private readonly params: SQLInputValue[];
  constructor(db: DatabaseSync, sql: string, params: SQLInputValue[] = []) {
    this.db = db;
    this.sql = sql;
    this.params = params;
  }
  bind(...params: unknown[]): FakeStatement {
    return new FakeStatement(this.db, this.sql, params.map((p) => (p === undefined ? null : p instanceof ArrayBuffer ? new Uint8Array(p) : (p as SQLInputValue))));
  }
  async first<T>(): Promise<T | null> {
    const row = this.db.prepare(this.sql).get(...this.params);
    return row === undefined ? null : ({ ...row } as T);
  }
  async all<T>(): Promise<{ results: T[]; success: true }> {
    return { results: this.db.prepare(this.sql).all(...this.params).map((r) => ({ ...r }) as T), success: true };
  }
  async run(): Promise<{ success: true; meta: { changes: number } }> {
    return this.runSync();
  }
  runSync(): { success: true; meta: { changes: number } } {
    const { changes } = this.db.prepare(this.sql).run(...this.params);
    return { success: true, meta: { changes: Number(changes) } };
  }
}

export class FakeD1 {
  readonly raw: DatabaseSync;
  /** When set, every statement throws (to test DB failure paths). */
  failing = false;
  /** When set, batch() runs this many statements inside its transaction and then fails (D1 error mid-batch). */
  failBatchAfter: number | null = null;

  constructor() {
    this.raw = new DatabaseSync(":memory:");
    this.raw.exec("PRAGMA foreign_keys = ON");
    const dir = new URL("../migrations/", import.meta.url);
    for (const file of readdirSync(dir).filter((f) => f.endsWith(".sql")).sort()) {
      this.raw.exec(readFileSync(new URL(file, dir), "utf8"));
    }
  }
  prepare(sql: string): FakeStatement {
    if (this.failing) throw new Error("d1 unavailable");
    return new FakeStatement(this.raw, sql);
  }
  async batch(statements: FakeStatement[]): Promise<unknown[]> {
    this.raw.exec("BEGIN");
    try {
      const out = statements.map((s, i) => {
        if (this.failBatchAfter !== null && i >= this.failBatchAfter) throw new Error("d1 batch failed");
        return s.runSync();
      });
      this.raw.exec("COMMIT");
      return out;
    } catch (e) {
      this.raw.exec("ROLLBACK");
      throw e;
    }
  }
  count(table: string): number {
    return Number((this.raw.prepare(`SELECT COUNT(*) AS n FROM ${table}`).get() as { n: number }).n);
  }
  asD1(): D1Database {
    return this as unknown as D1Database;
  }
}
