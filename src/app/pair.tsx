import { CameraView, useCameraPermissions } from 'expo-camera';
import { router, useFocusEffect } from 'expo-router';
import { useCallback, useRef, useState } from 'react';
import { KeyboardAvoidingView, ScrollView, StyleSheet, View } from 'react-native';

import SmsGateway from '../../modules/sms-gateway';
import { Button, Card, ErrorText, Field, Muted, useColors } from '@/components/ui';
import { PairingError, pair, parseQr } from '@/lib/pairing';
import type { PairingCode } from '@/lib/pairing';
import { requestPermissions } from '@/lib/permissions';

/** Povezava s strežnikom: QR koda s strani Naprave ali ročni vnos naslova in kode. */
export default function PairScreen() {
  const c = useColors();
  const [permission, requestCamera] = useCameraPermissions();
  const [scanning, setScanning] = useState(false);
  const [manual, setManual] = useState(false);
  const [url, setUrl] = useState('');
  const [code, setCode] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  // Kamera javi isto kodo večkrat zapored
  const handled = useRef(false);

  useFocusEffect(
    useCallback(() => {
      handled.current = false;

      return () => setScanning(false);
    }, []),
  );

  const connect = async (value: PairingCode) => {
    setBusy(true);
    setError(null);

    try {
      await pair(value);
      setScanning(false);
      // Brez dovoljenja za SMS se storitev zažene, a ne prevzema sporočil
      await requestPermissions();
      SmsGateway.start();
      router.replace('/');
    } catch (e) {
      setError(e instanceof PairingError ? e.message : 'Povezava ni uspela.');
      handled.current = false;
    } finally {
      setBusy(false);
    }
  };

  const startScan = async () => {
    setError(null);
    const result = permission?.granted ? permission : await requestCamera();

    if (result.granted) {
      handled.current = false;
      setScanning(true);
    } else {
      setError('Brez dovoljenja za kamero kodo vnesite ročno.');
      setManual(true);
    }
  };

  return (
    <KeyboardAvoidingView behavior="height" style={{ flex: 1, backgroundColor: c.background }}>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <Muted>
          V brskalniku odprite Moj SMS → Naprave → Poveži telefon. Telefon mora imeti SIM kartico, s katere bodo
          odhajala sporočila.
        </Muted>

        {scanning ? (
          <View style={styles.camera}>
            <CameraView
              style={StyleSheet.absoluteFill}
              facing="back"
              barcodeScannerSettings={{ barcodeTypes: ['qr'] }}
              onBarcodeScanned={({ data }) => {
                if (handled.current || busy) return;
                const value = parseQr(data);

                if (!value) {
                  setError('To ni QR koda za povezavo z Moj SMS.');
                  return;
                }
                handled.current = true;
                void connect(value);
              }}
            />
          </View>
        ) : (
          <Button title="Skeniraj QR kodo" onPress={() => void startScan()} loading={busy && !manual} />
        )}

        {scanning && <Button title="Prekliči" variant="outline" onPress={() => setScanning(false)} />}

        {error && <ErrorText>{error}</ErrorText>}

        {manual ? (
          <Card title="Ročni vnos">
            <Field
              label="Naslov strežnika"
              value={url}
              onChangeText={setUrl}
              placeholder="moj-sms.si"
              autoCapitalize="none"
              autoCorrect={false}
              keyboardType="url"
            />
            <Field
              label="Koda"
              value={code}
              onChangeText={setCode}
              placeholder="AAJ52-626PY"
              autoCapitalize="characters"
              autoCorrect={false}
            />
            <Button
              title="Poveži"
              loading={busy}
              disabled={!url.trim() || code.replace(/[^a-z0-9]/gi, '').length < 10}
              onPress={() => void connect({ url, code })}
            />
          </Card>
        ) : (
          <Button title="Vnesi kodo ročno" variant="outline" onPress={() => setManual(true)} />
        )}
      </ScrollView>
    </KeyboardAvoidingView>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 16 },
  camera: { aspectRatio: 1, borderRadius: 16, overflow: 'hidden', backgroundColor: '#000' },
});
