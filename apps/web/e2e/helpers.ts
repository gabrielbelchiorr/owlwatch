import { expect, type Page } from '@playwright/test';
import { createHmac } from 'node:crypto';
export async function formLogin(page: Page) {
  await page.goto('/');
  await page.getByLabel('E-mail', { exact: true }).fill(process.env.OP_FORM_EMAIL!);
  await page.getByLabel('Senha', { exact: true }).fill(process.env.OP_FORM_PASSWORD!);
  await page.getByRole('button', { name: 'Entrar no workspace' }).click();
  await expect(page.getByRole('heading', { name: 'Sua operação, em perspectiva.' })).toBeVisible();
}
export async function action(page: Page, path: string, data: unknown) {
  const csrf = await (await page.request.get('/api/v1/auth/csrf')).json();
  const response = await page.request.post(path, { headers: { 'X-CSRF-TOKEN': csrf.token }, data });
  expect(response.status()).toBe(200);
  return response;
}
export function totp(secret: string): string {
  let value = 0,
    bits = 0;
  const bytes: number[] = [];
  for (const c of secret) {
    value = (value << 5) | 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'.indexOf(c);
    bits += 5;
    if (bits >= 8) {
      bytes.push((value >> (bits - 8)) & 255);
      bits -= 8;
    }
  }
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)));
  const digest = createHmac('sha1', Buffer.from(bytes)).update(counter).digest(),
    offset = digest[19] & 15;
  return String((digest.readUInt32BE(offset) & 0x7fffffff) % 1000000).padStart(6, '0');
}
