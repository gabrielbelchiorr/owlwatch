import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { ops } from '../../lib/operations';
import { newService, parseImport } from '../../lib/monitors';
import { useFormFocus } from '../../components/accessibility';
import { Button, Panel } from './common';

type Line = { name: string; endpoint: string; error?: string };

export function ImportServices({ close }: { close: () => void }) {
  const focus = useFormFocus();
  const client = useQueryClient();
  const [text, setText] = useState('');
  const [result, setResult] = useState<Line[]>([]);
  const lines = parseImport(text);
  const run = useMutation({
    mutationFn: async () => {
      const done: Line[] = [];
      // Um por vez: cada linha tem o próprio resultado e uma falha não derruba as outras.
      for (const line of lines) {
        try {
          await ops.save(newService(line.name, line.endpoint));
          done.push(line);
        } catch (e) {
          done.push({ ...line, error: e instanceof Error ? e.message : 'Falha ao cadastrar.' });
        }
        setResult([...done]);
      }
      return done;
    },
    onSuccess: (done) => {
      void client.invalidateQueries({ queryKey: ['ops'] });
      // Só o que falhou continua no campo, pronto para corrigir e tentar de novo.
      setText(
        done
          .filter((l) => l.error)
          .map((l) => `${l.name}, ${l.endpoint}`)
          .join('\n'),
      );
    },
  });
  const failed = result.filter((l) => l.error);
  return (
    <Panel title="Importar vários de uma vez">
      <form
        ref={focus}
        className="op-form"
        onSubmit={(e) => {
          e.preventDefault();
          if (!run.isPending && lines.length) run.mutate();
        }}
      >
        <label>
          Um endereço por linha
          <textarea
            value={text}
            onChange={(e) => setText(e.target.value)}
            rows={6}
            spellCheck={false}
            placeholder={
              'exemplo.com.br\nLoja, https://loja.exemplo.com.br\nE-mail, tcp://mail.exemplo.com.br:587'
            }
          />
          <small>
            Para dar um nome, escreva “nome, endereço”. Cada um é checado a cada 60 segundos.
          </small>
        </label>
        <div className="op-form-actions">
          <Button pending={run.isPending} disabled={!lines.length || lines.length > 100}>
            {lines.length > 1 ? `Importar ${lines.length} endereços` : 'Importar'}
          </Button>
          <Button type="button" variant="ghost" onClick={close}>
            Fechar
          </Button>
        </div>
        {!!result.length && (
          <div role="status">
            <p>
              {result.length - failed.length} de {result.length} cadastrados.
            </p>
            {failed.map((l) => (
              <p className="op-import-error" key={l.name + l.endpoint}>
                {l.name}: {l.error}
              </p>
            ))}
          </div>
        )}
      </form>
    </Panel>
  );
}
