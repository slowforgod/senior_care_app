"""Hold an inherited lease until the owned process group is gone."""
import json
import os
import signal
import subprocess
import sys
import time


def main():
    status_path, fd_text, *argv = sys.argv[1:]
    fd = int(fd_text)
    interrupted = False
    child = None
    def stop(_signum, _frame):
        nonlocal interrupted
        interrupted = True
        if child is not None:
            try:
                os.killpg(child.pid, signal.SIGTERM)
            except (ProcessLookupError, PermissionError):
                pass
    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGINT, stop)
    child = subprocess.Popen(argv, start_new_session=True, pass_fds=(fd,))
    if interrupted:
        stop(signal.SIGTERM, None)
    rc = child.wait()
    cleanup = True
    try:
        os.killpg(child.pid, 0)
    except ProcessLookupError:
        pass
    except PermissionError:
        cleanup = False
        while True:
            try:
                os.killpg(child.pid, 0)
            except ProcessLookupError:
                break
            except PermissionError:
                pass
            time.sleep(0.1)
    else:
        cleanup = False
        try:
            os.killpg(child.pid, signal.SIGTERM)
        except (ProcessLookupError, PermissionError):
            pass
        deadline = time.monotonic() + 2
        while time.monotonic() < deadline:
            try:
                os.killpg(child.pid, 0)
            except ProcessLookupError:
                break
            except PermissionError:
                pass
            time.sleep(0.05)
        else:
            try:
                os.killpg(child.pid, signal.SIGKILL)
            except (ProcessLookupError, PermissionError):
                pass
        # Never release the inherited lease while a process group still exists.
        while True:
            try:
                os.killpg(child.pid, 0)
            except ProcessLookupError:
                break
            except PermissionError:
                pass
            time.sleep(0.1)
    with open(status_path, 'x', encoding='utf-8') as f:
        json.dump({'exit_code': rc, 'cleanup': cleanup, 'pid': child.pid}, f)
        f.flush()
        os.fsync(f.fileno())
    return 0


if __name__ == '__main__':
    sys.exit(main())
