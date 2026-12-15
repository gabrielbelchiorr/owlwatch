import { ApiError } from './api';

export function saveFile(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export async function exportCsv(path: string) {
  if (!path.startsWith('/api/v1/exports/')) throw new Error('Exportação inválida.');
  let response: Response;
  try {
    response = await fetch(path, { credentials: 'same-origin', cache: 'no-store' });
  } catch {
    throw new ApiError(0, 'Não foi possível conectar ao servidor para exportar. Tente novamente.');
  }
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    throw new ApiError(
      response.status,
      problem.detail ?? problem.title ?? 'Não foi possível exportar.',
    );
  }
  if (!response.headers.get('Content-Type')?.startsWith('text/csv'))
    throw new Error('Resposta de exportação inválida.');
  const filename =
    response.headers.get('Content-Disposition')?.match(/filename="([\w.-]+)"/)?.[1] ??
    'owlwatch.csv';
  const blob = await response.blob();
  saveFile(blob, filename);
  return {
    truncated: response.headers.get('X-Export-Truncated') === 'true',
    generatedAt: response.headers.get('X-Export-Generated-At'),
  };
}
