# stt-compare

Compares the on-device Whisper (ggml-small q5_1) with the relay's `/v1/transcribe` (OpenAI `gpt-4o-mini-transcribe`)
on the same Korean recordings and prints CER per sentence. See the docstring of `compare.py` for options.

- Recordings are **not** in the repository: `~/Desktop/harness/stt-samples/*.wav` + `reference.txt`
  (`q01.wav<TAB>reference sentence`, one line per file).
- The relay side only runs against a local `wrangler dev` on loopback (never the deployed relay).
  `--start-relay` writes a temporary `relay/.dev.vars` and `relay/.stt-compare.wrangler.toml` and removes both.
  This sends the recordings to OpenAI through the local relay.

```bash
python3 scripts/stt-compare/compare.py --self-test
python3 scripts/stt-compare/compare.py --build-whisper-cli --start-relay
```
