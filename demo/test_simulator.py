"""Verificações HTTP reais, somente em loopback e porta efêmera."""
import http.client
import json
import threading
import time
import unittest
from simulator import Handler, lock, state
from http.server import ThreadingHTTPServer


class SimulatorTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = ThreadingHTTPServer(('127.0.0.1', 0), Handler)
        cls.server.request_queue_size = 32
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=2)

    def setUp(self):
        with lock:
            state.update(mode='healthy', started=time.monotonic(), calls=0)

    def request(self, method, path):
        connection = http.client.HTTPConnection('127.0.0.1', self.server.server_port, timeout=3)
        try:
            connection.request(method, path)
            response = connection.getresponse()
            return response.status, json.loads(response.read())
        finally:
            connection.close()

    def test_burst_issues_bounded_http_requests_to_own_server(self):
        status, body = self.request('POST', '/control/burst')
        self.assertEqual(status, 200)
        self.assertEqual(body['requests'], 32)
        self.assertEqual(body['successful'], 32)
        with lock:
            self.assertEqual(state['calls'], 32)

    def test_scenario_transitions_and_recovers_without_waiting_eighty_seconds(self):
        for elapsed, expected, code in [(0, 'healthy', 200), (25, 'degraded', 200), (50, 'error', 500), (85, 'healthy', 200)]:
            with lock:
                state.update(mode='scenario', started=time.monotonic() - elapsed)
            status, body = self.request('GET', '/probe')
            self.assertEqual(status, code)
            self.assertEqual(body.get('scenario', body['status']), expected)

    def test_arbitrary_control_destination_is_rejected(self):
        status, _ = self.request('POST', '/control/https://external.example')
        self.assertEqual(status, 400)
        with lock:
            self.assertEqual(state['mode'], 'healthy')


if __name__ == '__main__':
    unittest.main()
