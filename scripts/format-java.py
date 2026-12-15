"""Formatação opcional com google-java-format 2.0.0 e Java 21, sem alterar a lógica.

Baixe o all-deps.jar da release oficial e informe --jar. Nenhum binário é incluído.
"""
import argparse
import os
from pathlib import Path
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--jar', type=Path, required=True)
parser.add_argument('--check', action='store_true')
args = parser.parse_args()
if not args.jar.is_file():
    parser.error('Informe o caminho de google-java-format-2.0.0-all-deps.jar.')
root = Path(__file__).resolve().parents[1]
java = str(Path(os.environ['JAVA_HOME']) / 'bin' / 'java') if 'JAVA_HOME' in os.environ else 'java'
options = ['--aosp', '--cleanup=false', '--skip-sorting-imports', '--skip-removing-unused-imports',
           '--skip-reordering-modifiers', '--skip-reflowing-long-strings']
options += ['--dry-run', '--set-exit-if-changed'] if args.check else ['--replace']
files = sorted((root / 'apps/api/src').rglob('*.java'))
subprocess.run([java, '-jar', str(args.jar.resolve()), *options, *map(str, files)], check=True)
