"""Cria segredos exclusivamente locais sem sobrescrever os existentes nem exibi-los."""
from pathlib import Path
import secrets, base64, os
root=Path(__file__).resolve().parents[1]/'.secrets';root.mkdir(exist_ok=True);root.chmod(0o700)
for name,value in [('mfa_key',base64.b64encode(secrets.token_bytes(32)).decode()),('telemetry_key',secrets.token_hex(32)),('grafana_password',secrets.token_urlsafe(24))]:
 p=root/name
 if not p.exists():
  # newline fixo: no Windows o padrão grava CRLF e o Grafana inclui o CR na senha.
  with p.open('x',newline='\n') as f:f.write(value+'\n')
  p.chmod(0o644) # arquivo legível pelo processo não-root do container; pasta host 0700
print('Segredos locais prontos. Preserve mfa_key para continuar descriptografando os segredos MFA.')
