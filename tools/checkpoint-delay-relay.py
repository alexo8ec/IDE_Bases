"""Insert variable TCP delay between a checkpoint test and its loopback fixture."""

import argparse
from contextlib import contextmanager
import itertools
from pathlib import Path
import select
import signal
import socket
import socketserver
from threading import Lock, Thread
import time


class Delay:
    def __init__(self):
        self._sequence = itertools.cycle((1, 2, 3))
        self._lock = Lock()
        self.chunks = 0
        self.total_ms = 0

    def wait(self):
        with self._lock:
            delay_ms = next(self._sequence)
            self.chunks += 1
            self.total_ms += delay_ms
        time.sleep(delay_ms / 1000)


class Relay(socketserver.ThreadingTCPServer):
    daemon_threads = True

    def __init__(self, fixture_port, reply_marker=None):
        self.fixture = ("127.0.0.1", fixture_port)
        self.delay = Delay()
        self.reply_marker = reply_marker
        self.cut_replies = 0
        self._reply_lock = Lock()
        super().__init__(("127.0.0.1", 0), RelayConnection)

    def drop_reply(self):
        if self.reply_marker is None:
            return False
        with self._reply_lock:
            try:
                self.reply_marker.unlink()
            except FileNotFoundError:
                return False
            self.cut_replies += 1
            return True


class RelayConnection(socketserver.BaseRequestHandler):
    def handle(self):
        try:
            with socket.create_connection(self.server.fixture, timeout=5) as fixture:
                fixture.settimeout(None)
                peer = {self.request: fixture, fixture: self.request}
                readable = list(peer)
                while readable:
                    ready, _, _ = select.select(readable, [], [])
                    for source in ready:
                        chunk = source.recv(64 * 1024)
                        destination = peer[source]
                        if chunk:
                            if source is fixture and self.server.drop_reply():
                                return
                            self.server.delay.wait()
                            destination.sendall(chunk)
                        else:
                            readable.remove(source)
                            destination.shutdown(socket.SHUT_WR)
        except OSError:
            return


@contextmanager
def interrupted_route(port, folder):
    """Keep the same loopback destination available to the resumed writer."""
    marker = Path(folder) / "drop-commit-reply"
    with Relay(port, marker) as relay:
        thread = Thread(target=relay.serve_forever, daemon=True)
        thread.start()
        try:
            yield relay.server_address[1], marker
            if relay.cut_replies != 1:
                raise RuntimeError(f"Expected one missing server reply, got {relay.cut_replies}")
            print(f"TCP relay dropped one server reply and delayed {relay.delay.chunks} chunks "
                  f"by {relay.delay.total_ms} ms in total", flush=True)
        finally:
            relay.shutdown()
            thread.join()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture-port", type=int, required=True)
    parser.add_argument("--cut-marker", type=Path, help="New coordination file inside the disposable laboratory")
    options = parser.parse_args()
    if not 1024 < options.fixture_port < 65536 or options.fixture_port in (1433, 1521):
        parser.error("Use the nonstandard port of the disposable fixture")
    if options.cut_marker and (options.cut_marker.name != "drop-commit-reply" or options.cut_marker.exists()
                               or options.cut_marker.is_symlink() or not options.cut_marker.parent.is_dir()):
        parser.error("Use a fresh drop-commit-reply file in the laboratory directory")

    def stop(_signum, _frame):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, stop)
    with Relay(options.fixture_port, options.cut_marker) as server:
        print(f"TCP relay listening on {server.server_address[1]}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
        print(f"TCP relay forwarded {server.delay.chunks} chunks with {server.delay.total_ms} ms cumulative delay",
              flush=True)
        if options.cut_marker:
            print(f"TCP relay dropped {server.cut_replies} server replies", flush=True)
            if server.cut_replies != 1:
                raise SystemExit(1)


if __name__ == "__main__":
    main()
