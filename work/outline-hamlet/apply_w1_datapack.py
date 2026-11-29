"""Apply and verify w1_training.zip on a Paper 1.21.8 server directory."""
from __future__ import annotations

import argparse
import os
import subprocess
import threading
import time
from pathlib import Path

JAVA_EXE = Path.home() / (
    "AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe"
    "/LocalCache/Local/runtime/java-runtime-delta/windows-x64/java-runtime-delta/bin/java.exe"
)


def is_locked(lock_path: Path) -> bool:
    if not lock_path.exists():
        return False
    try:
        fd = os.open(str(lock_path), os.O_RDWR | getattr(os, "O_EXCL", 0))
        os.close(fd)
        return False
    except OSError:
        return True


def make_temp_qa_properties(server_dir: Path, port: int = 25653) -> Path:
    tmp_dir = Path(r"C:\마인크래프트 로컬\v1-w1-client-qa")
    tmp_dir.mkdir(parents=True, exist_ok=True)
    lines = (server_dir / "server.properties").read_text(encoding="utf-8").splitlines()
    overrides = {
        "server-port": str(port),
        "online-mode": "false",
        "enforce-secure-profile": "false",
        "network-compression-threshold": "-1",
    }
    out = []
    for line in lines:
        replaced = False
        for k, v in overrides.items():
            if line.startswith(f"{k}="):
                out.append(f"{k}={v}")
                replaced = True
                break
        if not replaced:
            out.append(line)
    tmp_props = tmp_dir / f"apply-temp-{port}.properties"
    tmp_props.write_text("\n".join(out) + "\n", encoding="utf-8")
    return tmp_props


def run_apply(server_dir: Path, log_path: Path, temp_config: bool = False) -> None:
    log_path.parent.mkdir(parents=True, exist_ok=True)
    tmp_props = make_temp_qa_properties(server_dir, 25653) if temp_config else None
    cmd = [
        str(JAVA_EXE),
        "-Xms512M",
        "-Xmx3G",
        "-jar",
        "paper-1.21.8-60.jar",
        "--nogui",
    ]
    if tmp_props is not None:
        cmd.extend(["--config", str(tmp_props)])

    def wait_for(marker: str, timeout: float = 120.0) -> str:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if log_path.exists():
                txt = log_path.read_text(encoding="utf-8", errors="replace")
                if marker in txt:
                    return txt
            if proc.poll() is not None:
                txt = log_path.read_text(encoding="utf-8", errors="replace") if log_path.exists() else ""
                raise RuntimeError(f"Server exited early ({proc.returncode}) before {marker!r}.\nTail:\n{txt[-2000:]}")
            time.sleep(0.25)
        txt = log_path.read_text(encoding="utf-8", errors="replace") if log_path.exists() else ""
        raise RuntimeError(f"Timeout waiting for {marker!r}.\nTail:\n{txt[-2000:]}")

    def send(line: str) -> None:
        assert proc.stdin is not None
        proc.stdin.write((line + "\n").encode("utf-8"))
        proc.stdin.flush()

    with log_path.open("wb") as lf:
        proc = subprocess.Popen(
            cmd,
            cwd=str(server_dir),
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
        )

        def pump() -> None:
            assert proc.stdout is not None
            for line in iter(proc.stdout.readline, b""):
                lf.write(line)
                lf.flush()

        t = threading.Thread(target=pump, daemon=True)
        t.start()
        try:
            wait_for("For help, type", timeout=300.0)
            time.sleep(1.0)
            send('datapack enable "file/w1_training.zip"')
            time.sleep(2.0)
            send("function w1_training:load")
            time.sleep(2.0)
            send("function w1_training:build")
            wait_for("W1_TRAINING_BUILD_DONE", timeout=60.0)
            send("function w1_training:verify")
            wait_for("W1_TRAINING_VERIFY_OK 20", timeout=30.0)
            send("function w1_training:unload")
            time.sleep(1.0)
            send("function atlas_hamlet:load")
            time.sleep(2.0)
            send("function atlas_hamlet:verify")
            wait_for("ATLAS_HAMLET_VERIFY_OK 53", timeout=30.0)
            send("function atlas_hamlet:unload")
            time.sleep(1.0)
            send("save-all flush")
            wait_for("Saved the game", timeout=60.0)
            send("stop")
            proc.wait(timeout=90.0)
        finally:
            if proc.poll() is None:
                try:
                    send("stop")
                    proc.wait(timeout=30.0)
                except Exception:
                    proc.terminate()
            t.join(timeout=3.0)
            if tmp_props is not None and tmp_props.exists():
                tmp_props.unlink()

    lock_path = server_dir / "world_three_continents_outline" / "session.lock"
    # Give OS a moment to release file handles
    time.sleep(0.5)
    print("W1_APPLY_SUCCESS", "session_lock_locked=", is_locked(lock_path))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server_dir", type=Path)
    parser.add_argument("--log", type=Path, required=True)
    parser.add_argument("--temp-config", action="store_true")
    args = parser.parse_args()
    run_apply(args.server_dir, args.log, temp_config=args.temp_config)


if __name__ == "__main__":
    main()
