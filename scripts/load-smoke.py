"""Carga curta, exclusivamente no laboratório local com profile demo.

Não mede capacidade/SLA. Não aceita alvos remotos nem usa dados reais.
"""
import argparse
import concurrent.futures
import http.cookiejar
import json
import statistics
import time
import urllib.parse
import urllib.request
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', default='http://127.0.0.1:8080')
    parser.add_argument('--requests', type=int, default=200)
    parser.add_argument('--concurrency', type=int, default=20)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    target = urllib.parse.urlsplit(args.base_url)
    if target.scheme != 'http' or target.hostname not in ('127.0.0.1', 'localhost') or target.username or target.password or target.query or target.fragment or target.path not in ('', '/'):
        parser.error('Use somente uma origem HTTP localhost do laboratório.')
    if not 1 <= args.requests <= 1000 or not 1 <= args.concurrency <= 20:
        parser.error('Limites: 1–1000 requisições e 1–20 workers.')
    base = args.base_url.rstrip('/')
    jar = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(jar))
    with opener.open(base + '/api/v1/auth/csrf', timeout=5) as response:
        csrf = json.load(response)['token']
    request = urllib.request.Request(base + '/api/v1/demo/access', data=b'', method='POST', headers={'X-CSRF-TOKEN': csrf})
    with opener.open(request, timeout=10) as response:
        assert response.status == 200, 'Ative o profile demo no laboratório.'
    cookie = '; '.join(f'{item.name}={item.value}' for item in jar)

    def read(_):
        started = time.perf_counter()
        client = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            request = urllib.request.Request(base + '/api/v1/reporting/dashboard?hours=1', headers={'Cookie': cookie})
            with client.open(request, timeout=10) as response:
                payload = json.load(response)
                valid = response.status == 200 and 'services' in payload
            return (time.perf_counter() - started) * 1000, valid
        except Exception:
            return (time.perf_counter() - started) * 1000, False

    started = time.perf_counter()
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        results = list(pool.map(read, range(args.requests)))
    elapsed = time.perf_counter() - started
    times = sorted(item[0] for item in results)
    report = {'kind': 'local-read-smoke-not-capacity-benchmark', 'requests': args.requests, 'concurrency': args.concurrency,
              'successful': sum(item[1] for item in results), 'errors': sum(not item[1] for item in results),
              'elapsedSeconds': round(elapsed, 3), 'meanMs': round(statistics.mean(times), 2),
              'p50Ms': round(times[len(times) // 2], 2), 'p95Ms': round(times[max(0, int(len(times) * .95) - 1)], 2)}
    serialized = json.dumps(report, indent=2)
    if args.output:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(serialized + '\n')
    print(serialized)
    if report['errors']:
        raise SystemExit(1)


if __name__ == '__main__':
    main()
