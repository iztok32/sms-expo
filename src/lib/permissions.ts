import { PermissionsAndroid, Platform } from 'react-native';
import type { Permission } from 'react-native';

/** Dovoljenja, ki jih aplikacija potrebuje za pošiljanje, z razlago za uporabnika. */
export const PERMISSIONS: { permission: Permission; label: string; required: boolean }[] = [
  {
    permission: PermissionsAndroid.PERMISSIONS.SEND_SMS,
    label: 'Pošiljanje SMS',
    required: true,
  },
  {
    permission: PermissionsAndroid.PERMISSIONS.READ_PHONE_STATE,
    label: 'SIM kartice (izbira kartice pri pošiljanju)',
    required: false,
  },
  {
    permission: PermissionsAndroid.PERMISSIONS.READ_PHONE_NUMBERS,
    label: 'Telefonska številka SIM kartice',
    required: false,
  },
  ...(Platform.OS === 'android' && Number(Platform.Version) >= 33
    ? [
        {
          permission: PermissionsAndroid.PERMISSIONS.POST_NOTIFICATIONS,
          label: 'Obvestilo o stanju pošiljanja',
          required: false,
        },
      ]
    : []),
];

export async function checkPermissions(): Promise<Record<string, boolean>> {
  const result: Record<string, boolean> = {};

  for (const { permission } of PERMISSIONS) {
    result[permission] = await PermissionsAndroid.check(permission);
  }

  return result;
}

/** Vpraša za vsa manjkajoča dovoljenja; vrne, ali je pošiljanje SMS dovoljeno. */
export async function requestPermissions(): Promise<boolean> {
  const result = await PermissionsAndroid.requestMultiple(PERMISSIONS.map((p) => p.permission));

  return result[PermissionsAndroid.PERMISSIONS.SEND_SMS] === PermissionsAndroid.RESULTS.GRANTED;
}
