"""Pure-Python transparent TCP latency/jitter proxy for Stage 2 combat sync verification.
Preserves strict FIFO TCP stream order per direction while injecting configurable
one-way latency and jitter (e.g., 0ms local, 50ms+50ms=100ms RTT, 90ms+/-30ms=180ms RTT+jitter).
"""
import argparse
import queue
import random
import socket
import threading
import time
from typing import Optional


class TcpDelayProxy:
    def __init__(
        self,
        listen_host: str = "127.0.0.1",
        listen_port: int = 25652,
        target_host: str = "127.0.0.1",
        target_port: int = 25651,
        c2s_delay_ms: float = 0.0,
        s2c_delay_ms: float = 0.0,
        jitter_ms: float = 0.0,
        seed: int = 42,
    ):
        self.listen_host = listen_host
        self.listen_port = listen_port
        self.target_host = target_host
        self.target_port = target_port
        self.c2s_delay_ms = c2s_delay_ms
        self.s2c_delay_ms = s2c_delay_ms
        self.jitter_ms = jitter_ms
        self._rng = random.Random(seed)
        self._lock = threading.Lock()
        self._stop_event = threading.Event()
        self._server_sock: Optional[socket.socket] = None
        self._accept_thread: Optional[threading.Thread] = None
        self._conns = []

    def set_profile(self, c2s_delay_ms: float, s2c_delay_ms: float, jitter_ms: float) -> None:
        with self._lock:
            self.c2s_delay_ms = max(0.0, c2s_delay_ms)
            self.s2c_delay_ms = max(0.0, s2c_delay_ms)
            self.jitter_ms = max(0.0, jitter_ms)

    def start(self) -> None:
        srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind((self.listen_host, self.listen_port))
        srv.listen(16)
        srv.settimeout(0.5)
        self._server_sock = srv
        self._stop_event.clear()
        self._accept_thread = threading.Thread(target=self._accept_loop, daemon=True)
        self._accept_thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._server_sock is not None:
            try:
                self._server_sock.close()
            except OSError:
                pass
        for s in list(self._conns):
            try:
                s.close()
            except OSError:
                pass
        self._conns.clear()
        if self._accept_thread is not None:
            self._accept_thread.join(timeout=2.0)

    def __enter__(self):
        self.start()
        return self

    def __exit__(self, *_):
        self.stop()

    def _accept_loop(self) -> None:
        assert self._server_sock is not None
        while not self._stop_event.is_set():
            try:
                client_sock, _ = self._server_sock.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            try:
                server_sock = socket.create_connection((self.target_host, self.target_port), timeout=5.0)
                client_sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                server_sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            except OSError:
                client_sock.close()
                continue

            self._conns.extend([client_sock, server_sock])
            threading.Thread(
                target=self._pipe, args=(client_sock, server_sock, True), daemon=True
            ).start()
            threading.Thread(
                target=self._pipe, args=(server_sock, client_sock, False), daemon=True
            ).start()

    def _next_delay_sec(self, is_c2s: bool) -> float:
        with self._lock:
            base = self.c2s_delay_ms if is_c2s else self.s2c_delay_ms
            jit = self.jitter_ms
            j = self._rng.uniform(-jit, jit) if jit > 0.0 else 0.0
        return max(0.0, base + j) / 1000.0

    def _pipe(self, src: socket.socket, dst: socket.socket, is_c2s: bool) -> None:
        send_q: "queue.Queue[Optional[tuple[float, bytes]]]" = queue.Queue()
        src.settimeout(0.5)

        def sender() -> None:
            while True:
                item = send_q.get()
                if item is None:
                    break
                deliver_at, data = item
                rem = deliver_at - time.monotonic()
                if rem > 0.0:
                    time.sleep(rem)
                try:
                    dst.sendall(data)
                except OSError:
                    break
            try:
                dst.shutdown(socket.SHUT_WR)
            except OSError:
                pass

        st = threading.Thread(target=sender, daemon=True)
        st.start()
        last_deliver = 0.0
        try:
            while not self._stop_event.is_set():
                try:
                    chunk = src.recv(16384)
                except socket.timeout:
                    continue
                except OSError:
                    break
                if not chunk:
                    break
                now = time.monotonic()
                delay = self._next_delay_sec(is_c2s)
                deliver_at = max(last_deliver, now + delay)
                last_deliver = deliver_at
                send_q.put((deliver_at, chunk))
        finally:
            send_q.put(None)
            st.join(timeout=2.0)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--listen-port", type=int, default=25652)
    ap.add_argument("--target-port", type=int, default=25651)
    ap.add_argument("--c2s-ms", type=float, default=0.0)
    ap.add_argument("--s2c-ms", type=float, default=0.0)
    ap.add_argument("--jitter-ms", type=float, default=0.0)
    args = ap.parse_args()

    with TcpDelayProxy(
        listen_port=args.listen_port,
        target_port=args.target_port,
        c2s_delay_ms=args.c2s_ms,
        s2c_delay_ms=args.s2c_ms,
        jitter_ms=args.jitter_ms,
    ):
        print(
            f"TcpDelayProxy listening 127.0.0.1:{args.listen_port} -> 127.0.0.1:{args.target_port} "
            f"(c2s={args.c2s_ms}ms, s2c={args.s2c_ms}ms, jitter=+/-{args.jitter_ms}ms)",
            flush=True,
        )
        try:
            while True:
                time.sleep(1.0)
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
