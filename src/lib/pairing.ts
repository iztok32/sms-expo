import * as Device from 'expo-device';
import { Platform } from 'react-native';

import SmsGateway from '../../modules/sms-gateway';

/** Vsebina QR kode s strani Naprave: {"v":1,"url":"https://…","code":"AAJ52626PY"} */
export type PairingCode = { url: string; code: string };

export function parseQr(data: string): PairingCode | null {
  try {
    const value = JSON.parse(data) as { v?: number; url?: unknown; code?: unknown };

    if (value.v !== 1 || typeof value.url !== 'string' || typeof value.code !== 'string') {
      return null;
    }

    return { url: value.url, code: value.code };
  } catch {
    return null;
  }
}

/** Normalizira ročno vpisan naslov (brez sheme → https://). */
export function normalizeUrl(input: string): string {
  const url = input.trim().replace(/\/+$/, '');

  return /^https?:\/\//i.test(url) ? url : `https://${url}`;
}

export class PairingError extends Error {}

/**
 * Zamenja enkratno kodo za žeton naprave in ga shrani v modul (šifrirano).
 * Vrne ime naprave in podjetja.
 */
export async function pair({ url, code }: PairingCode): Promise<{ device: string; company: string }> {
  const server = normalizeUrl(url);

  if (!server.startsWith('https://') && !SmsGateway.allowsHttp) {
    throw new PairingError('Naslov strežnika mora biti https://.');
  }

  let response: Response;

  try {
    response = await fetch(`${server}/api/device/v1/pair`, {
      method: 'POST',
      headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
      body: JSON.stringify({
        code,
        model: [Device.manufacturer, Device.modelName].filter(Boolean).join(' ') || 'Android',
        os_version: String(Platform.Version),
        app_version: SmsGateway.getAppVersion(),
      }),
    });
  } catch {
    throw new PairingError('Strežnik ni dosegljiv. Preverite naslov in internetno povezavo.');
  }

  const body = (await response.json().catch(() => null)) as {
    token?: string;
    device?: { name: string };
    company?: { name: string };
    message?: string;
    errors?: Record<string, string[]>;
  } | null;

  if (response.status !== 201 || !body?.token) {
    const message = body?.errors ? Object.values(body.errors)[0]?.[0] : body?.message;
    throw new PairingError(message ?? `Povezava ni uspela (napaka ${response.status}).`);
  }

  SmsGateway.configure(server, body.token, body.device?.name ?? null, body.company?.name ?? null);

  return { device: body.device?.name ?? '', company: body.company?.name ?? '' };
}
