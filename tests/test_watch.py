"""端末操作なしで復旧処理と TCP 通信を検証する。"""

import argparse
import importlib.util
import io
from pathlib import Path
import shlex
import socket
import sys
import threading
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location(
    "tailadb_watch", Path(__file__).resolve().parents[1] / "tools/tailadb_watch.py"
)
watch = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = watch
spec.loader.exec_module(watch)


class Server:
    def __init__(self, probes):
        self.probes = iter(probes)
        self.actions = []

    def start(self):
        self.actions.append("start")

    def close(self):
        self.actions.append("close")

    def probe(self):
        return next(self.probes)

    def reconnect(self):
        self.actions.append("reconnect")

    def pending_auth(self):
        return False


class WirelessAdbTest(unittest.TestCase):
    device = "100.64.0.10:5555"

    @staticmethod
    def response(text, code=0):
        return watch.subprocess.CompletedProcess([], code, text + "\n", "")

    def request(self, arguments, responses):
        with (
            patch.object(sys, "argv", ["watch", "--adb", "adb", "--device", self.device, *arguments]),
            patch.object(sys, "stdout", new_callable=io.StringIO) as output,
            patch.object(sys, "stderr", new_callable=io.StringIO) as errors,
            patch.object(watch.subprocess, "run", side_effect=responses) as run,
            patch.object(watch.time, "sleep"),
            patch.object(watch, "phone_health") as health,
            patch.object(watch, "OwnedServer") as server,
        ):
            code = watch.main()
            health.assert_not_called()
            server.assert_not_called()
        commands = []
        for call in run.call_args_list:
            self.assertTrue(0 < call.kwargs["timeout"] <= 10)
            self.assertFalse(call.kwargs.get("shell"))
            commands.append(call.args[0])
        return code, output.getvalue().strip(), errors.getvalue(), commands

    def test_enable_on_existing_server_waits_for_tls_port(self):
        code, output, errors, commands = self.request(
            ["--enable-wireless-adb", "--server-port", "5040"],
            [self.response("TAILADB\tWIRELESS_ADB\tENABLED"), self.response("-1"),
             self.response("37601"), self.response("1")],
        )
        self.assertEqual((code, errors), (0, ""))
        self.assertEqual(output, "ENABLED adb_wifi_enabled=1 service.adb.tls.port=37601")
        for command in commands:
            self.assertEqual(command[:6], ["adb", "-P", "5040", "-s", self.device, "shell"])
        remote = shlex.split(" ".join(commands[0][6:]))
        self.assertEqual(remote[:2], ["/data/local/tmp/net.ryuya_dev.tailadb/su", "-c"])
        self.assertEqual(len(remote), 3)
        self.assertIn("pm path net.ryuya_dev.tailadb", remote[2])
        self.assertTrue(remote[2].endswith('libtailadb_exec.so" --wireless-adb on'))
        self.assertEqual(commands[1][-2:], ["/system/bin/getprop", "service.adb.tls.port"])
        self.assertEqual(commands[-1][-4:], ["/system/bin/settings", "get", "global", "adb_wifi_enabled"])

    def test_disable_and_status_are_single_requests(self):
        for flag, operation in (("--disable-wireless-adb", "off"), ("--wireless-adb-status", "status")):
            code, output, errors, commands = self.request(
                [flag], [self.response("TAILADB\tWIRELESS_ADB\tDISABLED"), self.response("0")]
            )
            self.assertEqual((code, output, errors), (0, "DISABLED adb_wifi_enabled=0", ""))
            self.assertEqual(len(commands), 2)
            self.assertEqual(commands[0][:4], ["adb", "-s", self.device, "shell"])
            self.assertIn("--wireless-adb " + operation, commands[0][-1])

    def test_android_can_revert_a_request_or_report_no_port(self):
        for value, expected in (("0", 2), ("1", 0)):
            code, output, _, _ = self.request(
                ["--enable-wireless-adb"],
                [self.response("TAILADB\tWIRELESS_ADB\tENABLED"),
                 *[self.response(port) for port in ("", "0", "65536", "１２３", "12\n34")],
                 self.response(value)],
            )
            self.assertEqual(code, expected)
            self.assertIn("adb_wifi_enabled=" + value, output)
            self.assertNotIn("port=", output)

    def test_errors_and_unverified_values_do_not_report_success(self):
        for state, code, value in (
            ("ENABLED", 1, "1"), ("DISABLED", 0, "0"), ("UNKNOWN", 0, "null"),
            ("ERROR", 1, "1"), ("ENABLED", 0, "1\n0"),
        ):
            responses = [self.response("TAILADB\tWIRELESS_ADB\t" + state, code)]
            if state == "ENABLED" and not code:
                responses.append(self.response("39001"))
            result, output, _, _ = self.request(
                ["--enable-wireless-adb"], [*responses, self.response(value)]
            )
            self.assertEqual(result, 2)
            self.assertFalse(output.startswith("ENABLED"))
            self.assertNotIn("port=", output)

    def test_denial_malformed_response_or_timeout_never_retries_a_write(self):
        for response in (self.response("su: denied", 1), self.response("ENABLED"),
                         self.response("TAILADB\tWIRELESS_ADB\tENABLED\nextra"),
                         watch.subprocess.TimeoutExpired("adb", 10), FileNotFoundError("adb")):
            code, output, errors, commands = self.request(["--enable-wireless-adb"], [response])
            self.assertEqual((code, output, len(commands)), (2, "", 1))
            self.assertIn("request failed", errors)

    def test_mutually_exclusive_options_and_bad_ports(self):
        with patch.object(watch.subprocess, "run") as run, patch.object(sys, "stderr", io.StringIO()):
            for arguments in (["--enable-wireless-adb", "--disable-wireless-adb"],
                              ["--wireless-adb-status", "--server-port", "65536"],
                              ["--server-port", "5040"]):
                with patch.object(sys, "argv", ["watch", "--adb", "adb", "--device", self.device, *arguments]):
                    with self.assertRaises(SystemExit):
                        watch.main()
            run.assert_not_called()


class WatchTest(unittest.TestCase):
    def test_local_failures_are_not_reported_as_phone_outages(self):
        server = Server([])
        with patch.object(watch, "phone_health", return_value=("READY", 1)):
            for error in (OSError("port busy"), FileNotFoundError("adb"), TimeoutError("startup")):
                with self.subTest(error=error), patch.object(server, "start", side_effect=error):
                    result = watch.check_connection("100.64.0.10", 5556, server, watch.Recovery())
                    self.assertEqual(result, f"LOCAL_ADB_ERROR: {error}")
            with patch.object(server, "probe", side_effect=ValueError("invalid local response")):
                result = watch.check_connection("100.64.0.10", 5556, server, watch.Recovery())
                self.assertIn("LOCAL_ADB_ERROR", result)

    def test_port_reservation_and_adb_launch_are_local_failures(self):
        server = watch.OwnedServer("adb", "100.64.0.10:5555")
        with (
            patch.object(watch, "phone_health", return_value=("READY", 1)),
            patch.object(watch.socket, "socket") as socket_factory,
            patch.object(watch.subprocess, "Popen", side_effect=FileNotFoundError("adb")) as launch,
        ):
            local = socket_factory.return_value.__enter__.return_value
            local.bind.side_effect = OSError("port busy")
            result = watch.check_connection("100.64.0.10", 5556, server, watch.Recovery())
            self.assertEqual(result, "LOCAL_ADB_ERROR: port busy")
            launch.assert_not_called()
            local.bind.side_effect = None
            local.getsockname.return_value = ("127.0.0.1", 5038)
            result = watch.check_connection("100.64.0.10", 5556, server, watch.Recovery())
            self.assertEqual(result, "LOCAL_ADB_ERROR: adb")
            launch.assert_called_once()

    def test_phone_error_skips_local_server(self):
        server = Server([])
        with patch.object(watch, "phone_health", side_effect=TimeoutError()):
            result = watch.check_connection("100.64.0.10", 5556, server, watch.Recovery())
        self.assertEqual(result, "WAITING_FOR_PHONE")
        self.assertEqual(server.actions, [])

    def test_endpoint_rejects_lan_shell_and_invalid_ports(self):
        for endpoint in ["127.0.0.1:5555", "192.168.1.2:5555", "100.64.0.10:1", "x;whoami:5555"]:
            with self.assertRaises(argparse.ArgumentTypeError):
                watch.endpoint(endpoint)
        self.assertEqual(watch.endpoint("100.64.0.10:5555"), ("100.64.0.10", 5555))

    def test_other_host_and_network_wait_never_touch_adb(self):
        server = Server([])
        recovery = watch.Recovery()
        for state in ["OTHER_HOST", "WAITING"]:
            self.assertEqual(recovery.step(state, server, 100), state)
        self.assertEqual(server.actions, [])

    def test_live_transport_survives_network_handover(self):
        server = Server([True, True])
        recovery = watch.Recovery()
        for now in [100, 200]:
            self.assertEqual(recovery.step("CHECK_ADB_SERVER", server, now), "CONNECTED")
        self.assertNotIn("close", server.actions)
        self.assertNotIn("reconnect", server.actions)

    def test_reconnect_before_server_restart(self):
        server = Server([False, True])
        self.assertEqual(watch.Recovery().step("READY", server, 100), "RECONNECTED")
        self.assertEqual(server.actions, ["start", "reconnect"])

    def test_persistently_stuck_adb_restarts_only_owned_server(self):
        server = Server([False] * 4)
        recovery = watch.Recovery()
        self.assertEqual(recovery.step("CHECK_ADB_SERVER", server, 100), "ADB_NOT_RESPONDING")
        self.assertEqual(recovery.step("CHECK_ADB_SERVER", server, 105), "SERVER_RESTARTED")
        self.assertEqual(server.actions.count("close"), 1)

    def test_restart_cooldown_and_healthy_reset(self):
        server = Server([False] * 8 + [True])
        recovery = watch.Recovery()
        for now in [100, 105, 110, 115]:
            recovery.step("READY", server, now)
        self.assertEqual(server.actions.count("close"), 1)
        self.assertEqual(recovery.step("READY", server, 120), "CONNECTED")
        self.assertEqual(recovery.failures, 0)

    def test_hung_disconnect_still_restarts_owned_server(self):
        server = Server([False, False])
        recovery = watch.Recovery()
        with patch.object(
            server, "reconnect", side_effect=watch.subprocess.TimeoutExpired("adb", 4)
        ):
            self.assertEqual(recovery.step("CHECK_ADB_SERVER", server, 100), "ADB_NOT_RESPONDING")
            self.assertEqual(recovery.step("CHECK_ADB_SERVER", server, 105), "SERVER_RESTARTED")
        self.assertEqual(server.actions.count("close"), 1)

    def test_auth_handshake_is_not_reset_on_every_poll(self):
        server = Server([False, False, True])
        recovery = watch.Recovery()
        with patch.object(server, "pending_auth", return_value=True):
            self.assertEqual(recovery.step("READY", server, 100), "WAITING_FOR_ADB_AUTH")
            self.assertEqual(recovery.step("READY", server, 102), "WAITING_FOR_ADB_AUTH")
        self.assertEqual(server.actions, ["start", "start"])
        self.assertEqual(recovery.step("READY", server, 105), "CONNECTED")

    def receive(self, payload):
        listener = socket.socket()
        listener.bind(("127.0.0.1", 0))
        listener.listen(1)
        port = listener.getsockname()[1]

        def reply():
            try:
                with listener.accept()[0] as client:
                    client.sendall(payload)
            finally:
                listener.close()

        thread = threading.Thread(target=reply, daemon=True)
        thread.start()
        try:
            return watch.phone_health("127.0.0.1", port)
        finally:
            thread.join(timeout=3)

    def test_actual_tcp_health_record(self):
        self.assertEqual(
            self.receive(b"TAILADB_HEALTH\t1\tCHECK_ADB_SERVER\t42\n"), ("CHECK_ADB_SERVER", 42)
        )

    def test_malformed_and_unauthorized_tcp_are_not_ready(self):
        for record in [
            b"",
            b"HELLO\n",
            b"TAILADB_HEALTH\t2\tREADY\t1\n",
            b"TAILADB_HEALTH\t1\tREADY\t1\nextra",
            b"x" * 128,
        ]:
            with self.assertRaises(ValueError):
                self.receive(record)

    def test_owned_process_only_never_global_kill_server(self):
        server = watch.OwnedServer("adb", "100.64.0.10:5555")
        with patch.object(watch.subprocess, "Popen") as popen:
            child = popen.return_value
            child.poll.return_value = None
            with patch.object(watch.socket, "create_connection"):
                server.start()
            command = popen.call_args.args[0]
            self.assertEqual(command[1], "-L")
            self.assertTrue(command[2].startswith("tcp:localhost:"))
            self.assertEqual(command[-2:], ["server", "nodaemon"])
            self.assertIn("--one-device", command)
            self.assertEqual(popen.call_args.kwargs["env"]["ADB_MDNS_AUTO_CONNECT"], "0")
            server.close()
            child.terminate.assert_called_once()
            self.assertNotIn("kill-server", command)

    def test_smart_socket_probe_with_fragmented_responses(self):
        listener = socket.socket()
        listener.bind(("127.0.0.1", 0))
        listener.listen(1)
        server = watch.OwnedServer("adb", "100.64.0.10:5555")
        server.port = listener.getsockname()[1]
        server.process = unittest.mock.Mock()
        server.process.poll.return_value = None
        requests = []

        def reply():
            try:
                with listener.accept()[0] as client:
                    for expected in [b"host:transport:100.64.0.10:5555", b"shell:echo TAILADB_OK"]:
                        length = int(server.receive(client, 4), 16)
                        requests.append(server.receive(client, length))
                        client.sendall(b"OK")
                        client.sendall(b"AY")
                    client.sendall(b"TAILADB_")
                    client.sendall(b"OK\n")
            finally:
                listener.close()

        thread = threading.Thread(target=reply, daemon=True)
        thread.start()
        self.assertTrue(server.probe())
        thread.join(timeout=3)
        self.assertEqual(requests, [b"host:transport:100.64.0.10:5555", b"shell:echo TAILADB_OK"])

    def test_missing_owned_server_never_auto_starts_a_client_server(self):
        server = watch.OwnedServer("adb", "100.64.0.10:5555")
        with patch.object(watch.subprocess, "Popen") as popen:
            self.assertFalse(server.probe())
            popen.assert_not_called()

    def test_first_connect_proceeds_when_no_old_transport_exists(self):
        server = watch.OwnedServer("adb", "100.64.0.10:5555")
        with patch.object(
            server, "host", side_effect=[OSError("not connected"), "connected to device"]
        ) as request:
            self.assertTrue(server.reconnect())
        self.assertEqual(
            [call.args[0] for call in request.call_args_list],
            ["host:disconnect:100.64.0.10:5555", "host:connect:100.64.0.10:5555"],
        )


if __name__ == "__main__":
    unittest.main()
