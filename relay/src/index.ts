// Cloudflare Worker entry. All logic lives in worker.ts so it can be tested without the Workers runtime.

import { DEFAULT_UPSTREAM_TIMEOUT_MS, handle, type Env, type LogEntry } from "./worker.ts";
import { RagBundle, type RagData } from "./rag/bundle.ts";
import { runDailyPurge } from "./history.ts";
// Committed (src/rag/data/SHA256SUMS, checked by test/rag-bundle-golden.test.ts); regenerate with scripts/build-rag-data.ts.
import ragData from "./rag/data/rag-data.json" with { type: "json" };
import ragVectors from "./rag/data/rag-vectors.bin";

let rag: RagBundle | null | undefined;
/** Decoded once per isolate; a bad bundle disables /v1/ask (503) instead of failing every route. */
function ragBundle(): RagBundle | null {
  if (rag === undefined) {
    try {
      rag = new RagBundle(ragData as RagData, ragVectors);
    } catch {
      rag = null;
    }
  }
  return rag;
}

// One structured line per request: status, latency, outcome code, credits. Never bodies (spec §7.4).
const log = (entry: LogEntry) => console.log(JSON.stringify(entry));

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    return handle(request, env, {
      fetch: (input, init) => fetch(input, init),
      now: () => Date.now(),
      log,
      upstreamTimeoutMs: DEFAULT_UPSTREAM_TIMEOUT_MS,
      rag: ragBundle,
      waitUntil: (work) => ctx.waitUntil(work),
    });
  },

  /** Daily Cron Trigger (wrangler.toml [triggers], 03:00 KST): deletes conversation turns older than 7 days
   *  and check-in summaries older than 90 days. */
  async scheduled(_controller: ScheduledController, env: Env, ctx: ExecutionContext): Promise<void> {
    ctx.waitUntil(runDailyPurge(env, Date.now, log));
  },
};
