"""Ensaio destrutivo apenas em laboratório descartável criado por esta execução.

Não recebe URL, banco, compose ou comandos de produção. Requer Docker Compose.
"""
import argparse
import http.cookiejar
import json
import os
from pathlib import Path
import secrets
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid


class Client:
    def __init__(self, base):
        self.base = base
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))

    def request(self, path, data=None, form=False):
        headers = {}
        if data is not None:
            status, csrf = self.request('/api/v1/auth/csrf')
            assert status == 200
            headers['X-CSRF-TOKEN'] = csrf['token']
            if form:
                body = urllib.parse.urlencode(data).encode()
                headers['Content-Type'] = 'application/x-www-form-urlencoded'
            else:
                body = json.dumps(data).encode()
                headers['Content-Type'] = 'application/json'
        else:
            body = None
        try:
            response = self.opener.open(urllib.request.Request(self.base + path, data=body, headers=headers), timeout=9)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            content = response.read()
            return response.status, json.loads(content) if content else None


def eventually(action, predicate, timeout=80):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            result = action()
            if predicate(result):
                return result
        except (OSError, urllib.error.URLError):
            pass
        time.sleep(.5)
    raise AssertionError('Prazo excedido durante o ensaio local.')


def run(lab):
    """Mesmo contrato para o adaptador Docker e a validação nativa isolada."""
    client = Client(lab.base)
    report = {'scope': 'isolated-operational-fault-lab', 'backend': lab.kind, 'checks': []}
    lab.start()
    eventually(lambda: client.request('/actuator/health/readiness'), lambda r: r[0] == 200)
    password = secrets.token_urlsafe(24)
    email = 'fault-' + uuid.uuid4().hex + '@example.test'
    status, _ = client.request('/api/v1/auth/register', {'displayName': 'Fault Lab', 'organizationName': 'Disposable Lab', 'email': email, 'password': password})
    assert status == 201, 'Cadastro do laboratório falhou.'

    def login():
        assert client.request('/api/v1/auth/login', {'email': email, 'password': password}, form=True)[0] == 204
    login()
    original_user = client.request('/api/v1/auth/me')[1]['id']
    assert client.request('/api/v1/account/verification', {})[0] == 200
    pending_before = int(lab.sql("select count(*) from mail_outbox where status='PENDING'"))
    assert pending_before > 0
    status, monitor = client.request('/api/v1/services', {'name': 'Fault Lab Probe', 'description': 'Disposable target', 'endpoint': 'demo:checkout', 'environment': 'STAGING', 'ownerName': 'Lab', 'tags': 'fault-test', 'criticality': 'HIGH', 'intervalSeconds': 5, 'timeoutMs': 10000, 'latencyThresholdMs': 500, 'expectedStatus': 200, 'expectedContent': 'ok', 'runbook': 'Recover isolated lab.', 'sloTarget': 99, 'enabled': True, 'publicVisible': False})
    assert status == 200
    service = str(uuid.UUID(monitor['id']))
    count = lambda: int(lab.sql("select count(*) from check_results where service_id='" + service + "'"))
    eventually(count, lambda n: n > 0)
    assert client.request('/api/v1/demo/scenario', {'mode': 'timeout'})[0] == 200
    lease = eventually(lambda: lab.sql("select coalesce(lease_token::text,'') from monitored_services where id='" + service + "'"), bool, 25)
    lab.stop_api()  # interrupção abrupta com lease persistido
    before_restart = count()
    assert lab.sql("select lease_token::text from monitored_services where id='" + service + "'") == lease
    lab.start_api()
    eventually(lambda: client.request('/actuator/health/readiness'), lambda r: r[0] == 200)
    assert client.request('/api/v1/auth/me')[0] == 401  # sessão em memória não sobrevive
    login()
    assert client.request('/api/v1/auth/me')[1]['id'] == original_user
    assert client.request('/api/v1/demo/scenario', {'mode': 'healthy'})[0] == 200
    eventually(count, lambda n: n > before_restart)
    report['checks'].append({'name': 'abrupt-api-restart-and-expired-lease', 'passed': True, 'userPreserved': True, 'sessionRequiredNewLogin': True})
    assert int(lab.sql("select count(*) from mail_outbox where status='PENDING'")) == pending_before
    report['checks'].append({'name': 'pending-outbox-preserved-across-restart', 'passed': True, 'pendingMessages': pending_before, 'deliveryEnabled': False})

    before_database = count()
    try:
        lab.stop_database()
        readiness = eventually(lambda: client.request('/actuator/health/readiness'), lambda r: r[0] == 503, 35)
        report['checks'].append({'name': 'readiness-with-database-offline', 'passed': True, 'status': readiness[0]})
    finally:
        lab.start_database()
    eventually(lambda: client.request('/actuator/health/readiness'), lambda r: r[0] == 200)
    eventually(count, lambda n: n > before_database)
    assert client.request('/api/v1/auth/me')[1]['id'] == original_user
    duplicates = int(lab.sql('select count(*) from (select service_id,scheduled_at from check_results group by 1,2 having count(*)>1) d'))
    active_duplicates = int(lab.sql("select count(*) from (select service_id from incidents where status<>'RESOLVED' group by 1 having count(*)>1) d"))
    assert duplicates == active_duplicates == 0
    report['checks'].append({'name': 'database-recovery-resumes-monitoring', 'passed': True, 'duplicateResults': duplicates, 'duplicateActiveIncidents': active_duplicates})
    report['passed'] = True
    return report


class DockerLab:
    kind = 'docker-compose-postgresql-17.11'
    def __init__(self, root, port):
        self.root = root
        self.base = f'http://127.0.0.1:{port}'
        self.project = 'owlwatch-fault-' + uuid.uuid4().hex[:12]
        self.env = dict(os.environ, OP_FAULT_PASSWORD=secrets.token_urlsafe(24), OP_FAULT_PORT=str(port))
        self.command = ['docker', 'compose', '-f', str(root/'compose.fault-test.yaml'), '-p', self.project]

    def compose(self, *args, capture=False):
        return subprocess.run([*self.command, *args], cwd=self.root, env=self.env, check=True, text=True, stdout=subprocess.PIPE if capture else None).stdout

    def guard(self, service):
        identifier = self.compose('ps', '-a', '-q', service, capture=True).strip()
        assert identifier, 'Container descartável não encontrado.'
        label = subprocess.check_output(['docker', 'inspect', '--format', '{{index .Config.Labels "dev.owlwatch.testlab"}}', identifier], text=True).strip()
        assert label == 'true', 'Operação recusada fora do laboratório.'

    def start(self):
        self.compose('up', '-d', '--build')
    def stop_api(self):
        self.guard('api')
        self.compose('kill', '-s', 'SIGKILL', 'api')
    def start_api(self):
        self.compose('up', '-d', 'api')
    def stop_database(self):
        self.guard('db')
        self.compose('stop', '-t', '5', 'db')
    def start_database(self):
        self.compose('start', 'db')
    def sql(self, query):
        return self.compose('exec', '-T', 'db', 'psql', '-U', 'owlwatch', '-d', 'owlwatch_fault_test', '-tAc', query, capture=True).strip()
    def close(self):
        self.compose('down', '-v', '--remove-orphans')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--allow-local-interruptions', action='store_true', required=True)
    parser.add_argument('--port', type=int, default=18080)
    parser.add_argument('--output', type=Path, default=Path('fault-results.json'))
    args = parser.parse_args()
    if not 1024 <= args.port <= 65535:
        parser.error('Escolha uma porta local não privilegiada.')
    lab = DockerLab(Path(__file__).resolve().parents[1], args.port)
    try:
        try:
            report = run(lab)
        except Exception:
            # Diagnóstico: sem os logs da API, um prazo excedido no CI não diz nada.
            subprocess.run([*lab.command, 'ps', '-a'], cwd=lab.root, env=lab.env)
            subprocess.run([*lab.command, 'logs', '--no-color', '--tail', '80', 'api'], cwd=lab.root, env=lab.env)
            raise
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(json.dumps(report, indent=2) + '\n')
        print(json.dumps(report, indent=2))
    finally:
        lab.close()


if __name__ == '__main__':
    main()
