#!/usr/bin/env python3
"""Tail ADB の接続を復旧するか、接続済みの端末でワイヤレスデバッグを操作する。"""

import argparse
import ipaddress
import logging
import os
import shlex
import shutil
import signal
import socket
import subprocess
import sys
import time
from dataclasses import dataclass


LOG = logging.getLogger("tailadb")
STATES = {"READY", "CHECK_ADB_SERVER", "OTHER_HOST", "WAITING"}


def endpoint(value):
    try:
        address, port = value.rsplit(":", 1)
        ip = ipaddress.IPv4Address(address)
        port = int(port)
        if ip not in ipaddress.IPv4Network("100.64.0.0/10") or not 1024 <= port <= 65535:
            raise ValueError()
        return str(ip), port
    except ValueError as error:
        raise argparse.ArgumentTypeError(
            "Use a Tailscale IPv4:port, e.g. 100.64.0.10:5555"
        ) from error


def phone_health(address, port):
    # 端末から届く短いレコードを読むだけで、コマンドや秘密情報は送信しない。
    with socket.create_connection((address, port), timeout=2) as connection:
        connection.settimeout(2)
        record = bytearray()
        while b"\n" not in record and len(record) < 128:
            chunk = connection.recv(128 - len(record))
            if not chunk:
                break
            record.extend(chunk)
    fields = record.decode("ascii").rstrip("\n").split("\t")
    if (
        len(fields) != 4
        or fields[:2] != ["TAILADB_HEALTH", "1"]
        or fields[2] not in STATES
        or not fields[3].isdigit()
        or not record.endswith(b"\n")
        or record.count(b"\n") != 1
    ):
        raise ValueError("Unrecognized Tail ADB health record")
    return fields[2], int(fields[3])


class OwnedServer:
    """終了対象は自分で起動した子プロセスだけに限定する。"""

    def __init__(self, adb, device):
        self.adb = adb
        self.device = device
        self.process = None
        self.port = None
        self.environment = os.environ.copy()
        for name in ("ADB_SERVER_SOCKET", "ANDROID_ADB_SERVER_PORT", "ANDROID_ADB_SERVER_ADDRESS"):
            self.environment.pop(name, None)
        self.environment["ADB_MDNS_AUTO_CONNECT"] = "0"

    def start(self):
        if self.process is not None and self.process.poll() is None:
            return
        # 再起動ごとに空きポートを確保し、既存のサーバーは利用しない。
        with socket.socket() as temporary:
            temporary.bind(("127.0.0.1", 0))
            self.port = temporary.getsockname()[1]
        self.process = subprocess.Popen(
            [
                self.adb,
                "-L",
                f"tcp:localhost:{self.port}",
                "--one-device",
                self.device,
                "server",
                "nodaemon",
            ],
            stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            env=self.environment,
        )
        deadline = time.monotonic() + 3
        while time.monotonic() < deadline:
            if self.process.poll() is not None:
                raise OSError("Dedicated ADB server exited during startup")
            try:
                with socket.create_connection(("127.0.0.1", self.port), timeout=0.1):
                    LOG.info("Dedicated ADB server: adb -P %s -s %s", self.port, self.device)
                    return
            except OSError:
                time.sleep(0.05)
        self.close()
        raise TimeoutError("Dedicated ADB server did not start")

    def connection(self):
        if self.process is None or self.process.poll() is not None:
            raise OSError("Dedicated ADB server is not running")
        connection = socket.create_connection(("127.0.0.1", self.port), timeout=2)
        connection.settimeout(2)
        return connection

    @staticmethod
    def receive(connection, length):
        data = bytearray()
        while len(data) < length:
            chunk = connection.recv(length - len(data))
            if not chunk:
                raise OSError("ADB server closed the request")
            data.extend(chunk)
        return bytes(data)

    def request(self, connection, service):
        payload = service.encode("ascii")
        connection.sendall(f"{len(payload):04x}".encode("ascii") + payload)
        if self.receive(connection, 4) != b"OKAY":
            raise OSError("ADB server rejected the request")

    def host(self, service):
        # 専用プロセスが途中で終了しても他のサーバーを起動・利用しないよう直接通信する。
        with self.connection() as connection:
            self.request(connection, service)
            length = int(self.receive(connection, 4), 16)
            if length > 4096:
                raise ValueError("ADB response exceeds the protocol bound")
            return self.receive(connection, length).decode("ascii")

    def probe(self):
        try:
            with self.connection() as connection:
                self.request(connection, "host:transport:" + self.device)
                self.request(connection, "shell:echo TAILADB_OK")
                output = bytearray()
                while len(output) <= 256:
                    data = connection.recv(257 - len(output))
                    if not data:
                        return output.strip() == b"TAILADB_OK"
                    output.extend(data)
                return False
        except (OSError, ValueError):
            return False

    def reconnect(self):
        try:
            self.host("host:disconnect:" + self.device)
        except OSError:
            # 初回接続では切断対象がなくても正常。
            pass
        return "connected to" in self.host("host:connect:" + self.device)

    def pending_auth(self):
        for line in self.host("host:devices").splitlines():
            fields = line.split()
            if len(fields) >= 2 and fields[0] == self.device:
                return fields[1] == "unauthorized"
        return False

    def close(self):
        if self.process is not None:
            if self.process.poll() is None:
                self.process.terminate()
            try:
                self.process.wait(timeout=2)
            except subprocess.TimeoutExpired:
                self.process.kill()
                self.process.wait(timeout=2)
            self.process = None


@dataclass
class Recovery:
    failures: int = 0
    restart_after: float = 0
    auth_since: float | None = None

    def step(self, state, server, now):
        if state in ("WAITING", "OTHER_HOST"):
            # 別ホストの接続を確認処理で切断しない。
            return state
        server.start()
        if server.probe():
            self.failures = 0
            self.auth_since = None
            return "CONNECTED"
        try:
            if server.pending_auth():
                if self.auth_since is None:
                    self.auth_since = now
                if now - self.auth_since < 20:
                    return "WAITING_FOR_ADB_AUTH"
            server.reconnect()
            if server.probe():
                self.failures = 0
                self.auth_since = None
                return "RECONNECTED"
            if server.pending_auth():
                if self.auth_since is None:
                    self.auth_since = now
                if now - self.auth_since < 20:
                    return "WAITING_FOR_ADB_AUTH"
        except (OSError, subprocess.TimeoutExpired):
            # 切断処理のハングも専用サーバーの再起動判定に含める。
            pass
        self.failures += 1
        if self.failures >= 2 and now >= self.restart_after:
            server.close()
            server.start()
            try:
                server.reconnect()
            except (OSError, subprocess.TimeoutExpired):
                pass
            self.restart_after = now + 30
            self.failures = 0
            self.auth_since = None
            return "SERVER_RESTARTED"
        return "ADB_NOT_RESPONDING"


def check_connection(address, health_port, server, recovery):
    try:
        state, _generation = phone_health(address, health_port)
    except (OSError, ValueError):
        return "WAITING_FOR_PHONE"
    try:
        return recovery.step(state, server, time.monotonic())
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        return f"LOCAL_ADB_ERROR: {error}"


WIRELESS_VALUES = {"ENABLED": "1", "DISABLED": "0"}
WIRELESS_REQUESTS = {"on": "ENABLED", "off": "DISABLED", "status": None}


def wireless_adb(adb, device, operation, server_port=None):
    # 監視用サーバーを新しく作らず、指定された接続だけを使う。
    command = [adb]
    if server_port is not None:
        command.extend(["-P", str(server_port)])
    command.extend(["-s", device, "shell"])

    def shell(*arguments, timeout=4):
        return subprocess.run(
            [*command, *arguments], stdin=subprocess.DEVNULL, capture_output=True,
            text=True, errors="replace", timeout=timeout,
        )

    expected = WIRELESS_REQUESTS[operation]
    # 非公開サービスの起動制限に依存せず、許可済みの Tail ADB の su で同期実行する。
    # APK の更新で変わるディレクトリは端末側のパッケージマネージャーから得る。
    query = (
        'path=$(/system/bin/timeout 3 /system/bin/pm path net.ryuya_dev.tailadb) || exit 1; '
        'case "$path" in package:/*/base.apk*) ;; *) exit 1 ;; esac; '
        'apk=${path#package:}; '
        'exec "${apk%%/base.apk*}/lib/arm64/libtailadb_exec.so" --wireless-adb ' + operation
    )
    result = shell("/data/local/tmp/net.ryuya_dev.tailadb/su", "-c", shlex.quote(query), timeout=10)
    fields = result.stdout.removesuffix("\n").split("\t")
    if (len(fields) != 3 or fields[:2] != ["TAILADB", "WIRELESS_ADB"]
            or fields[2] not in (*WIRELESS_VALUES, "UNKNOWN", "ERROR")):
        raise ValueError("No valid Tail ADB response. Check the connection, app version and root access.")
    state = fields[2]

    port = None
    if result.returncode == 0 and state == "ENABLED":
        # Android の TLS 待受は設定変更より遅れて起動することがある。
        for attempt in range(5 if operation == "on" else 1):
            if attempt:
                time.sleep(0.4)
            try:
                prop = shell("/system/bin/timeout", "1", "/system/bin/getprop", "service.adb.tls.port", timeout=2)
            except subprocess.TimeoutExpired:
                break
            value = prop.stdout.removesuffix("\n")
            if prop.returncode != 0:
                break
            if value.isascii() and value.isdecimal() and len(value) <= 5 and 1 <= int(value) <= 65535:
                port = int(value)
                break

    # Android がネットワーク未承認などで直後にオフへ戻した場合も、実際の値を表示する。
    current = shell("/system/bin/timeout", "2", "/system/bin/settings", "get", "global", "adb_wifi_enabled")
    value = current.stdout.removesuffix("\n")
    if current.returncode != 0 or value not in ("0", "1"):
        value = "UNKNOWN"
    success = (
        result.returncode == 0 and state in WIRELESS_VALUES and WIRELESS_VALUES[state] == value
        and (expected is None or state == expected)
    )
    label = state if success else "UNKNOWN" if state == "UNKNOWN" else "ERROR"
    port_info = f" service.adb.tls.port={port}" if success and port else ""
    print(f"{label} adb_wifi_enabled={value}{port_info}")
    return 0 if success else 2


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True, type=endpoint)
    parser.add_argument("--adb", default=shutil.which("adb"))
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--once", action="store_true", help="Check once and exit")
    mode.add_argument("--enable-wireless-adb", dest="wireless", action="store_const", const="on",
                      help="Enable Android wireless debugging on the connected device")
    mode.add_argument("--disable-wireless-adb", dest="wireless", action="store_const", const="off",
                      help="Disable Android wireless debugging on the connected device")
    mode.add_argument("--wireless-adb-status", dest="wireless", action="store_const", const="status",
                      help="Check Android wireless debugging on the connected device")
    parser.add_argument("--server-port", type=int, help="Existing ADB server port for wireless debugging requests")
    args = parser.parse_args()
    if not args.adb:
        parser.error("Install Android Platform Tools or pass --adb /path/to/adb")
    address, port = args.device
    if args.server_port is not None and (not args.wireless or not 1 <= args.server_port <= 65535):
        parser.error("--server-port requires a wireless debugging request and a port from 1 to 65535")
    if args.wireless:
        try:
            return wireless_adb(args.adb, f"{address}:{port}", args.wireless, args.server_port)
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            print(f"Wireless ADB request failed: {error}", file=sys.stderr)
            return 2
    health_port = 65534 if port == 65535 else port + 1
    server = OwnedServer(args.adb, f"{address}:{port}")
    recovery = Recovery()
    previous = None
    delay = 1
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(message)s")

    def stop(_signal, _frame):
        raise KeyboardInterrupt()

    signal.signal(signal.SIGTERM, stop)
    try:
        while True:
            status = check_connection(address, health_port, server, recovery)
            delay = 5 if status == "CONNECTED" else min(delay * 2, 30)
            if status != previous:
                LOG.info(status)
                previous = status
            if args.once:
                return 0 if status in ("CONNECTED", "RECONNECTED") else 2
            time.sleep(delay)
    except KeyboardInterrupt:
        return 0
    finally:
        server.close()


if __name__ == "__main__":
    raise SystemExit(main())
