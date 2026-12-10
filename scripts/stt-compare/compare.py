#!/usr/bin/env python3
"""Compare on-device Whisper (ggml-small q5_1, the model the app used to bundle) with the relay's /v1/transcribe.

Recordings are never committed: they live outside the repository (default ~/Desktop/harness/stt-samples/*.wav) with a
reference.txt next to them, one line per file:

    q01.wav<TAB>혈압약은 아침에 먹어야 하나요

(`q01.wav|...` also works). For each file the script prints the reference, both transcripts and the character error
rate (CER, edit distance over the reference length, spaces and punctuation ignored), then the mean CER per engine.

Relay side: only a LOCAL `wrangler dev` (loopback). Any other host is refused, so this never runs against the deployed
relay. With --start-relay the script starts `wrangler dev --local` itself: it writes a temporary relay/.dev.vars (the
OpenAI key from .env `carefull_OPEN_API`, the sha256 of a throwaway token) and a temporary wrangler config that adds
the pending STT settings (README "Pending config"), and deletes both afterwards. wrangler.toml is not changed.

Whisper side: whisper.cpp `whisper-cli` (--whisper-cli, $PATH, or build/third-party/whisper-cli/bin/whisper-cli; build
it once with --build-whisper-cli from the pinned source archive that scripts/setup-whisper-ios.sh fetched). Same
settings as the app: language ko, the domain initial prompt, no timestamps.

Usage:
    python3 scripts/stt-compare/compare.py --start-relay
    python3 scripts/stt-compare/compare.py --relay http://127.0.0.1:8787 --token <token in the running .dev.vars>
    python3 scripts/stt-compare/compare.py --skip-relay          # Whisper only
    python3 scripts/stt-compare/compare.py --self-test           # CER sanity check, no audio
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import secrets
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RELAY_DIR = ROOT / "relay"
DEFAULT_SAMPLES = Path.home() / "Desktop/harness/stt-samples"
WHISPER_MODEL = ROOT / "build/app-assets/whisper/ggml-small-q5_1.bin"
WHISPER_ARCHIVE = ROOT / "build/third-party/whisper/whisper.cpp-1.8.2.tar.gz"
WHISPER_CLI_DIR = ROOT / "build/third-party/whisper-cli"
# Same as composeApp SpeechToTextSettings.INITIAL_PROMPT.
INITIAL_PROMPT = "고혈압 혈압약 수축기 이완기 나트륨 칼륨 mmHg"
PENDING_TOML = """
# --- added by scripts/stt-compare for this local run only (relay/README.md "Pending config") ---
[[ratelimits]]
name = "STT_RATE_LIMITER"
namespace_id = "1003"
simple = { limit = 10, period = 60 }
"""


# ---------------------------------------------------------------- CER

def normalize(text: str) -> str:
    text = unicodedata.normalize("NFC", text).lower()
    return "".join(ch for ch in text if ch.isalnum())


def edit_distance(a: str, b: str) -> int:
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def cer(reference: str, hypothesis: str | None) -> float | None:
    if hypothesis is None:
        return None
    ref, hyp = normalize(reference), normalize(hypothesis)
    if not ref:
        return None
    return edit_distance(ref, hyp) / len(ref)


def self_test() -> None:
    assert cer("혈압약은 아침에", "혈압약은 아침에.") == 0.0
    assert abs(cer("고혈압", "고협압") - 1 / 3) < 1e-9
    assert cer("가나다", "") == 1.0
    assert cer("가나다", None) is None
    print("self-test ok")


# ---------------------------------------------------------------- samples

def load_references(path: Path) -> dict[str, str]:
    refs: dict[str, str] = {}
    for n, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        sep = "\t" if "\t" in line else "|"
        if sep not in line:
            sys.exit(f"{path}:{n}: expected 'file.wav<TAB>reference'")
        name, text = line.split(sep, 1)
        refs[name.strip()] = text.strip()
    return refs


def to_16k_mono(src: Path, workdir: Path) -> Path:
    """The relay only takes 16 kHz mono PCM16; convert with macOS afconvert into a temp dir (deleted at the end)."""
    out = workdir / (src.stem + ".16k.wav")
    subprocess.run(["afconvert", "-f", "WAVE", "-d", "LEI16@16000", "-c", "1", str(src), str(out)], check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return out


# ---------------------------------------------------------------- whisper

def find_whisper_cli(explicit: str | None) -> Path | None:
    for candidate in [explicit, shutil.which("whisper-cli"), str(WHISPER_CLI_DIR / "bin/whisper-cli")]:
        if candidate and Path(candidate).is_file() and os.access(candidate, os.X_OK):
            return Path(candidate)
    return None


def build_whisper_cli() -> Path:
    if not WHISPER_ARCHIVE.is_file():
        sys.exit(f"missing {WHISPER_ARCHIVE}; run scripts/setup-whisper-ios.sh --skip-model first")
    src = WHISPER_CLI_DIR / "src"
    shutil.rmtree(WHISPER_CLI_DIR, ignore_errors=True)
    src.mkdir(parents=True)
    subprocess.run(["tar", "-xzf", str(WHISPER_ARCHIVE), "-C", str(src), "--strip-components", "1"], check=True)
    build = WHISPER_CLI_DIR / "build"
    subprocess.run(["cmake", "-S", str(src), "-B", str(build), "-DCMAKE_BUILD_TYPE=Release",
                    "-DWHISPER_BUILD_TESTS=OFF", "-DBUILD_SHARED_LIBS=OFF"], check=True)
    subprocess.run(["cmake", "--build", str(build), "--target", "whisper-cli", "-j", str(os.cpu_count() or 4)], check=True)
    (WHISPER_CLI_DIR / "bin").mkdir(exist_ok=True)
    cli = WHISPER_CLI_DIR / "bin/whisper-cli"
    shutil.copy2(build / "bin/whisper-cli", cli)
    return cli


def whisper_transcribe(cli: Path, wav: Path) -> tuple[str | None, float]:
    started = time.monotonic()
    proc = subprocess.run(
        [str(cli), "-m", str(WHISPER_MODEL), "-f", str(wav), "-l", "ko", "--prompt", INITIAL_PROMPT, "-nt", "-np"],
        capture_output=True, text=True)
    elapsed = time.monotonic() - started
    if proc.returncode != 0:
        return None, elapsed
    return " ".join(line.strip() for line in proc.stdout.splitlines() if line.strip()), elapsed


# ---------------------------------------------------------------- relay

def require_loopback(url: str) -> None:
    host = urllib.parse.urlparse(url).hostname
    if host not in ("127.0.0.1", "localhost", "::1"):
        sys.exit(f"refusing {url}: only a local `wrangler dev` relay (loopback) is allowed")


def relay_transcribe(base: str, token: str, wav: Path) -> tuple[str | None, float, str]:
    body = wav.read_bytes()
    req = urllib.request.Request(base.rstrip("/") + "/v1/transcribe", data=body, method="POST",
                                 headers={"Authorization": f"Bearer {token}", "Content-Type": "audio/wav"})
    started = time.monotonic()
    try:
        with urllib.request.urlopen(req, timeout=40) as res:
            text = json.loads(res.read().decode("utf-8")).get("text")
            return text, time.monotonic() - started, "200"
    except urllib.error.HTTPError as e:
        return None, time.monotonic() - started, str(e.code)
    except (urllib.error.URLError, TimeoutError) as e:
        return None, time.monotonic() - started, type(e).__name__


def read_env_value(name: str) -> str | None:
    env_file = ROOT / ".env"
    if not env_file.is_file():
        return None
    for line in env_file.read_text(encoding="utf-8").splitlines():
        if line.startswith(name + "="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    return None


class LocalRelay:
    """`wrangler dev --local` on loopback with throwaway secrets; everything it writes is removed on exit."""

    def __init__(self, port: int, model: str):
        self.port, self.model = port, model
        self.token = secrets.token_urlsafe(32)
        self.dev_vars = RELAY_DIR / ".dev.vars"
        self.config = RELAY_DIR / ".stt-compare.wrangler.toml"
        self.proc: subprocess.Popen | None = None

    def __enter__(self) -> "LocalRelay":
        key = read_env_value("carefull_OPEN_API")
        if not key:
            sys.exit(".env has no carefull_OPEN_API")
        if self.dev_vars.exists():
            sys.exit(f"{self.dev_vars} already exists; remove it (or run with --relay/--token against your own wrangler dev)")
        token_sha = hashlib.sha256(self.token.encode()).hexdigest()
        self.dev_vars.write_text(f"UPSTREAM_API_KEY={key}\nAPP_TOKEN_SHA256={token_sha}\n", encoding="utf-8")
        os.chmod(self.dev_vars, 0o600)
        self.config.write_text((RELAY_DIR / "wrangler.toml").read_text(encoding="utf-8") + PENDING_TOML, encoding="utf-8")
        self.proc = subprocess.Popen(
            ["npx", "wrangler", "dev", "--local", "--ip", "127.0.0.1", "--port", str(self.port), "-c", self.config.name,
             "--var", f"STT_MODEL_ID:{self.model}"],
            cwd=RELAY_DIR, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            try:
                socket.create_connection(("127.0.0.1", self.port), timeout=1).close()
                return self
            except OSError:
                if self.proc.poll() is not None:
                    break
                time.sleep(0.5)
        self.__exit__(None, None, None)
        sys.exit("wrangler dev did not start (try it by hand in relay/: npx wrangler dev --local)")

    @property
    def url(self) -> str:
        return f"http://127.0.0.1:{self.port}"

    def __exit__(self, *exc) -> None:
        if self.proc and self.proc.poll() is None:
            os.killpg(self.proc.pid, signal.SIGTERM)
            try:
                self.proc.wait(timeout=10)
            except subprocess.TimeoutExpired:
                os.killpg(self.proc.pid, signal.SIGKILL)
        for path in (self.dev_vars, self.config):
            path.unlink(missing_ok=True)


# ---------------------------------------------------------------- main

def fmt(v: float | None) -> str:
    return "  -  " if v is None else f"{v:5.3f}"


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--samples", type=Path, default=DEFAULT_SAMPLES)
    ap.add_argument("--reference", type=Path, help="default: <samples>/reference.txt")
    ap.add_argument("--relay", help="local relay base URL (loopback only)")
    ap.add_argument("--token", help="bearer token the running local relay accepts")
    ap.add_argument("--start-relay", action="store_true", help="start and stop wrangler dev --local here")
    ap.add_argument("--port", type=int, default=8787)
    ap.add_argument("--stt-model", default="gpt-4o-mini-transcribe")
    ap.add_argument("--whisper-cli")
    ap.add_argument("--build-whisper-cli", action="store_true")
    ap.add_argument("--skip-whisper", action="store_true")
    ap.add_argument("--skip-relay", action="store_true")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        self_test()
        return

    wavs = sorted(args.samples.glob("*.wav"))
    if not wavs:
        sys.exit(f"no recordings in {args.samples} (*.wav); nothing to compare")
    refs = load_references(args.reference or args.samples / "reference.txt")
    missing = [w.name for w in wavs if w.name not in refs]
    if missing:
        sys.exit(f"no reference line for: {', '.join(missing)}")

    cli = None
    if not args.skip_whisper:
        cli = build_whisper_cli() if args.build_whisper_cli else find_whisper_cli(args.whisper_cli)
        if cli is None:
            sys.exit("whisper-cli not found: pass --whisper-cli, or --build-whisper-cli, or --skip-whisper")
        if not WHISPER_MODEL.is_file():
            sys.exit(f"missing {WHISPER_MODEL}; run scripts/setup-whisper-ios.sh")

    relay_ctx = None
    if not args.skip_relay:
        if args.start_relay:
            relay_ctx = LocalRelay(args.port, args.stt_model)
        elif not (args.relay and args.token):
            sys.exit("relay: pass --start-relay, or --relay and --token for your own local wrangler dev, or --skip-relay")
        else:
            require_loopback(args.relay)

    results = []
    with tempfile.TemporaryDirectory(prefix="stt-compare-") as tmp, (relay_ctx or _Null()) as relay:
        base = None if args.skip_relay else (relay.url if relay_ctx else args.relay)
        token = relay.token if relay_ctx else args.token
        for wav in wavs:
            audio = to_16k_mono(wav, Path(tmp))
            ref = refs[wav.name]
            w_text, w_s = whisper_transcribe(cli, audio) if cli else (None, 0.0)
            r_text, r_s, r_status = relay_transcribe(base, token, audio) if base else (None, 0.0, "skipped")
            row = {"file": wav.name, "ref": ref, "whisper": w_text, "whisper_cer": cer(ref, w_text), "whisper_s": w_s,
                   "relay": r_text, "relay_cer": cer(ref, r_text), "relay_s": r_s, "relay_status": r_status}
            results.append(row)
            print(f"\n{wav.name}\n  ref     : {ref}")
            if cli:
                print(f"  whisper : {w_text}  (CER {fmt(row['whisper_cer'])}, {w_s:.1f}s)")
            if base:
                print(f"  relay   : {r_text}  (CER {fmt(row['relay_cer'])}, {r_s:.1f}s, HTTP {r_status})")

    print("\nfile                      whisper  relay")
    for r in results:
        print(f"{r['file'][:24]:<24}  {fmt(r['whisper_cer'])}  {fmt(r['relay_cer'])}")
    for engine in ("whisper", "relay"):
        values = [r[f"{engine}_cer"] for r in results if r[f"{engine}_cer"] is not None]
        if values:
            print(f"mean CER {engine:<8}: {sum(values) / len(values):.3f} over {len(values)}/{len(results)} files")


class _Null:
    url = None
    token = None

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return None


if __name__ == "__main__":
    main()
