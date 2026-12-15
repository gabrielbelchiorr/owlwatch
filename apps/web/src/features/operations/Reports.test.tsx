import { afterEach, expect, it, vi } from 'vitest';
import { incidentReportText, incidentDuration } from './IncidentReport';
import { incident } from '../../test/operations-fixtures';
import { exportCsv } from '../../lib/downloads';
afterEach(() => vi.unstubAllGlobals());
it('reports measured duration and unknown cause without inventing user impact', () => {
  expect(incidentDuration(incident)).toBe('2 min 30 s');
  const text = incidentReportText(incident);
  expect(text).toContain('Revisão ainda não registrada');
  expect(text).toContain('RESOLVED');
  expect(text).not.toContain('demo:checkout');
  expect(incidentDuration({ ...incident, resolvedAt: null })).toBeNull();
});
it('keeps supplied narrative as literal text in the portable report', () => {
  const text = incidentReportText({
    ...incident,
    postmortem: '<script>alert(1)</script>\nCausa: teste',
  });
  expect(text).toContain('<script>alert(1)</script>'); // TXT não é renderizado como HTML.
});
it('rejects unauthenticated downloads and never treats an error page as CSV', async () => {
  vi.stubGlobal(
    'fetch',
    vi
      .fn()
      .mockResolvedValue(
        new Response(JSON.stringify({ title: 'Sessão expirada' }), { status: 401 }),
      ),
  );
  await expect(exportCsv('/api/v1/exports/incidents.csv')).rejects.toThrow('Sessão expirada');
  vi.mocked(fetch).mockResolvedValue(
    new Response('<html>Login</html>', { headers: { 'Content-Type': 'text/html' } }),
  );
  await expect(exportCsv('/api/v1/exports/incidents.csv')).rejects.toThrow(
    'Resposta de exportação inválida',
  );
  await expect(exportCsv('https://external.example')).rejects.toThrow('Exportação inválida');
  vi.mocked(fetch).mockRejectedValue(new TypeError('Failed to fetch'));
  await expect(exportCsv('/api/v1/exports/incidents.csv')).rejects.toThrow(
    'Não foi possível conectar ao servidor para exportar',
  );
});
