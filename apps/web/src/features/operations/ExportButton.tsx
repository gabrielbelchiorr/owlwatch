import { useMutation } from '@tanstack/react-query';
import { exportCsv } from '../../lib/downloads';
import { Button, ErrorNotice, date } from './common';

export function ExportButton({ path, label = 'Exportar CSV' }: { path: string; label?: string }) {
  const exportation = useMutation({ mutationFn: () => exportCsv(path) });
  return (
    <div className="export-control">
      <Button
        variant="secondary"
        pending={exportation.isPending}
        onClick={() => exportation.mutate()}
      >
        {label}
      </Button>
      {exportation.error && <ErrorNotice>{exportation.error.message}</ErrorNotice>}
      {exportation.data && (
        <p role="status" className="field-hint">
          Arquivo preparado em {date(exportation.data.generatedAt)}.
          {exportation.data.truncated
            ? ' Limite de 10.000 linhas atingido; reduza o período para obter o restante.'
            : ' Exportação concluída.'}
        </p>
      )}
    </div>
  );
}
