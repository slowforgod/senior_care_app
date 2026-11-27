// Cloudflare Worker entry. All logic lives in worker.ts so it can be tested without the Workers runtime.

import { DEFAULT_UPSTREAM_TIMEOUT_MS, handle, type Env, type LogEntry } from "./worker.ts";

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    return handle(request, env, {
      fetch: (input, init) => fetch(input, init),
      now: () => Date.now(),
      // One structured line per request: status, latency, outcome code, credits. Never bodies (spec §7.4).
      log: (entry: LogEntry) => console.log(JSON.stringify(entry)),
      upstreamTimeoutMs: DEFAULT_UPSTREAM_TIMEOUT_MS,
    });
  },
};
