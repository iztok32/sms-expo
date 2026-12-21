import { Redirect, router, useFocusEffect } from 'expo-router';
import { useCallback, useState } from 'react';
import { Alert, AppState, ScrollView, StyleSheet, View } from 'react-native';

import SmsGateway from '../../modules/sms-gateway';
import type { GatewayState } from '../../modules/sms-gateway';
import { Button, Card, ErrorText, Muted, Row, useColors } from '@/components/ui';
import { PERMISSIONS, checkPermissions, requestPermissions } from '@/lib/permissions';

/** Stanje povezave in pošiljanja. */
export default function StatusScreen() {
  const c = useColors();
  const [state, setState] = useState<GatewayState>(() => SmsGateway.getState());
  const [granted, setGranted] = useState<Record<string, boolean>>({});
  const [busy, setBusy] = useState(false);

  // Osveževanje, dokler je zaslon odprt (tudi po vrnitvi iz sistemskih nastavitev)
  useFocusEffect(
    useCallback(() => {
      const refresh = () => {
        setState(SmsGateway.getState());
        void checkPermissions().then(setGranted);
      };
      refresh();
      const timer = setInterval(refresh, 2000);
      const subscription = AppState.addEventListener('change', (s) => s === 'active' && refresh());

      return () => {
        clearInterval(timer);
        subscription.remove();
      };
    }, []),
  );

  if (!state.paired) {
    return <Redirect href="/pair" />;
  }

  const canSend = granted[PERMISSIONS[0].permission] ?? false;
  const missing = PERMISSIONS.filter((p) => granted[p.permission] === false);

  const toggle = async () => {
    if (state.wantRunning) {
      SmsGateway.stop();
    } else {
      if (!canSend && !(await requestPermissions())) {
        Alert.alert('Ni dovoljenja', 'Brez dovoljenja za pošiljanje SMS telefon ne more pošiljati sporočil.');
        return;
      }
      SmsGateway.start();
    }
    setState(SmsGateway.getState());
  };

  const unpair = () =>
    Alert.alert('Odklopim telefon?', 'Telefon ne bo več pošiljal sporočil za to podjetje. Znova ga povežete s QR kodo.', [
      { text: 'Ne', style: 'cancel' },
      {
        text: 'Odklopi',
        style: 'destructive',
        onPress: async () => {
          setBusy(true);
          await SmsGateway.unpair();
          setBusy(false);
          router.replace('/pair');
        },
      },
    ]);

  const status = !state.wantRunning
    ? { text: 'Ustavljeno', tone: 'warning' as const }
    : !state.serverEnabled
      ? { text: 'Na strežniku izklopljeno', tone: 'warning' as const }
      : state.lastError
        ? { text: 'Težava', tone: 'danger' as const }
        : { text: 'Pošilja', tone: undefined };

  return (
    <ScrollView style={{ backgroundColor: c.background }} contentContainerStyle={styles.content}>
      <Card title="Povezava">
        <Row label="Podjetje" value={state.companyName ?? '–'} />
        <Row label="Naprava" value={state.deviceName ?? '–'} />
        <Row label="Strežnik" value={state.serverUrl?.replace(/^https?:\/\//, '') ?? '–'} />
        <Row label="Stanje" value={status.text} tone={status.tone} />
        <Row
          label="Zadnja povezava"
          value={state.lastSyncAt ? new Date(state.lastSyncAt).toLocaleTimeString('sl-SI') : 'še ne'}
        />
        {state.lastError && <ErrorText>{state.lastError}</ErrorText>}
      </Card>

      <Card title="Danes">
        <Row label="Poslano" value={state.sentToday} />
        <Row label="V vrsti na telefonu" value={state.queued} />
      </Card>

      <Button
        title={state.wantRunning ? 'Ustavi pošiljanje' : 'Začni pošiljati'}
        variant={state.wantRunning ? 'outline' : 'primary'}
        onPress={() => void toggle()}
      />

      {(missing.length > 0 || !state.ignoringBatteryOptimizations) && (
        <Card title="Nastavitve telefona">
          {missing.map((p) => (
            <Row key={p.permission} label={p.label} value={p.required ? 'manjka' : 'ni dovoljeno'} tone={p.required ? 'danger' : 'warning'} />
          ))}
          {missing.length > 0 && <Button title="Dovoli" variant="outline" onPress={() => void requestPermissions()} />}
          {missing.some((p) => p.required) && (
            <Muted>
              Če okna za dovoljenje ni, ga omogočite v nastavitvah aplikacije. Pri aplikaciji, nameščeni zunaj
              trgovine Google Play, Android morda najprej zahteva »Dovoli omejene nastavitve« (meni ⋮ v podatkih o
              aplikaciji).
            </Muted>
          )}
          {missing.length > 0 && (
            <Button title="Odpri nastavitve aplikacije" variant="outline" onPress={() => SmsGateway.openAppSettings()} />
          )}
          {!state.ignoringBatteryOptimizations && (
            <>
              <Muted>
                Android lahko aplikacijo v ozadju ustavi. Dovolite ji delovanje brez omejitev porabe baterije, telefon pa
                imejte priključen na polnilnik.
              </Muted>
              <Button
                title="Dovoli delovanje v ozadju"
                variant="outline"
                onPress={() => SmsGateway.requestIgnoreBatteryOptimizations()}
              />
            </>
          )}
        </Card>
      )}

      <View style={styles.actions}>
        <Button title="Zadnja sporočila" variant="outline" onPress={() => router.push('/messages')} />
        <Button title="Odklopi telefon" variant="danger" loading={busy} onPress={unpair} />
      </View>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 16 },
  actions: { gap: 12, marginTop: 8 },
});
