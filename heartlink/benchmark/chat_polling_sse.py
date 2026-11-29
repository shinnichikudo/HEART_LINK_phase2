#!/usr/bin/env python3
"""Compare polling request load with long-lived chat SSE connections using only the Python standard library."""

import argparse
import http.client
import math
import threading
import time
import urllib.error
import urllib.request
from collections import Counter
from pathlib import Path


class Metrics:
    def __init__(self):
        self.lock = threading.Lock()
        self.responses = 0
        self.errors = 0
        self.statuses = Counter()
        self.latencies_ms = []
        self.message_events = 0

    def record_response(self, status, latency_ms):
        with self.lock:
            self.responses += 1
            self.statuses[status] += 1
            self.latencies_ms.append(latency_ms)
            if status >= 400:
                self.errors += 1

    def record_error(self):
        with self.lock:
            self.errors += 1

    def record_message_event(self):
        with self.lock:
            self.message_events += 1

    def snapshot(self):
        with self.lock:
            return (self.responses, self.errors, dict(self.statuses),
                    list(self.latencies_ms), self.message_events)


def load_clients(filename):
    clients = []
    for line_number, raw_line in enumerate(Path(filename).read_text(encoding="utf-8").splitlines(), 1):
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        fields = line.split()
        if len(fields) != 2:
            raise SystemExit(f"{filename}:{line_number}: expected '<access_token> <match_id>'")
        clients.append((fields[0], fields[1]))
    if not clients:
        raise SystemExit("The credentials file has no clients")
    return clients


def polling_worker(base_url, token, match_id, interval, timeout, stop, metrics):
    url = f"{base_url}/api/v1/matches/{match_id}/messages?limit=20"
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
    while not stop.is_set():
        started = time.perf_counter()
        try:
            request = urllib.request.Request(url, headers=headers, method="GET")
            with urllib.request.urlopen(request, timeout=timeout) as response:
                response.read()
                metrics.record_response(response.status, (time.perf_counter() - started) * 1000)
        except urllib.error.HTTPError as error:
            metrics.record_response(error.code, (time.perf_counter() - started) * 1000)
            error.close()
        except (urllib.error.URLError, TimeoutError, OSError):
            metrics.record_error()
        remaining = interval - (time.perf_counter() - started)
        if remaining > 0:
            stop.wait(remaining)


def sse_worker(base_url, token, match_id, timeout, stop, metrics, connections, connections_lock):
    url = f"{base_url}/api/v1/matches/{match_id}/messages/stream"
    headers = {"Authorization": f"Bearer {token}", "Accept": "text/event-stream"}
    started = time.perf_counter()
    response = None
    try:
        request = urllib.request.Request(url, headers=headers, method="GET")
        response = urllib.request.urlopen(request, timeout=timeout)
        metrics.record_response(response.status, (time.perf_counter() - started) * 1000)
        with connections_lock:
            connections.append(response)
        for line in response:
            if stop.is_set():
                break
            if line.startswith(b"event: message.created"):
                metrics.record_message_event()
    except urllib.error.HTTPError as error:
        metrics.record_response(error.code, (time.perf_counter() - started) * 1000)
        error.close()
    except (urllib.error.URLError, TimeoutError, OSError, ValueError, http.client.HTTPException):
        if not stop.is_set():
            metrics.record_error()
    finally:
        if response is not None:
            with connections_lock:
                if response in connections:
                    connections.remove(response)
            response.close()


def percentile(values, fraction):
    if not values:
        return None
    ordered = sorted(values)
    return ordered[max(0, math.ceil(fraction * len(ordered)) - 1)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", required=True, help="For example http://localhost:8080")
    parser.add_argument("--credentials-file", required=True, help="One '<JWT> <match_id>' pair per line")
    parser.add_argument("--mode", choices=("polling", "sse"), required=True)
    parser.add_argument("--seconds", type=float, default=60)
    parser.add_argument("--poll-interval", type=float, default=2)
    parser.add_argument("--timeout", type=float, default=20)
    args = parser.parse_args()
    if args.seconds <= 0 or args.poll_interval <= 0 or args.timeout <= 0:
        parser.error("seconds, poll-interval, and timeout must be positive")

    clients = load_clients(args.credentials_file)
    base_url = args.base_url.rstrip("/")
    stop = threading.Event()
    metrics = Metrics()
    connections = []
    connections_lock = threading.Lock()
    workers = []
    for token, match_id in clients:
        if args.mode == "polling":
            target = polling_worker
            parameters = (base_url, token, match_id, args.poll_interval, args.timeout, stop, metrics)
        else:
            target = sse_worker
            parameters = (base_url, token, match_id, args.timeout, stop, metrics,
                          connections, connections_lock)
        worker = threading.Thread(target=target, args=parameters, daemon=True)
        workers.append(worker)

    started = time.monotonic()
    for worker in workers:
        worker.start()
    try:
        stop.wait(args.seconds)
    except KeyboardInterrupt:
        pass
    finally:
        stop.set()
        with connections_lock:
            open_connections = list(connections)
        for connection in open_connections:
            connection.close()
        for worker in workers:
            worker.join(timeout=2)

    elapsed = max(time.monotonic() - started, 0.001)
    responses, errors, statuses, latencies, message_events = metrics.snapshot()
    print(f"mode={args.mode} clients={len(clients)} seconds={elapsed:.1f}")
    print(f"http_responses={responses} errors={errors} response_rate={responses / elapsed:.2f}/s")
    print(f"status_counts={dict(sorted(statuses.items()))}")
    if latencies:
        print(f"response_latency_ms_p50={percentile(latencies, 0.50):.1f} "
              f"p95={percentile(latencies, 0.95):.1f}")
    if args.mode == "sse":
        print(f"message_created_events={message_events}")


if __name__ == "__main__":
    main()