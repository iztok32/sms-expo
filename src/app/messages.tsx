import { useFocusEffect } from 'expo-router';
import { useCallback, useState } from 'react';
import { FlatList, StyleSheet, Text, View } from 'react-native';

import SmsGateway from '../../modules/sms-gateway';
import type { LocalMessage, LocalMessageState } from '../../modules/sms-gateway';
import { Muted, useColors } from '@/components/ui';
import type { Colors } from '@/components/ui';

const LABELS: Record<LocalMessageState, string> = {
  pending: 'Čaka',
  sending: 'Pošiljam',
  submitted: 'Oddano',
  sent: 'Poslano',
  delivered: 'Dostavljeno',
  failed: 'Ni uspelo',
  skipped: 'Preskočeno',
};

function tone(state: LocalMessageState, c: Colors): string {
  if (state === 'failed') return c.danger;
  if (state === 'skipped') return c.muted;
  if (state === 'sent' || state === 'delivered') return c.primary;

  return c.warning;
}

/** Sporočila, ki jih je ta telefon prejel v pošiljanje (zadnjih 100). */
export default function MessagesScreen() {
  const c = useColors();
  const [messages, setMessages] = useState<LocalMessage[]>([]);

  useFocusEffect(
    useCallback(() => {
      const refresh = () => setMessages(SmsGateway.recentMessages(100));
      refresh();
      const timer = setInterval(refresh, 3000);

      return () => clearInterval(timer);
    }, []),
  );

  return (
    <FlatList
      style={{ backgroundColor: c.background }}
      contentContainerStyle={styles.content}
      data={messages}
      keyExtractor={(m) => `${m.id}:${m.attempt}`}
      ListEmptyComponent={<Muted>Telefon še ni prejel nobenega sporočila.</Muted>}
      renderItem={({ item }) => (
        <View style={[styles.item, { backgroundColor: c.card, borderColor: c.border }]}>
          <View style={styles.head}>
            <Text style={[styles.to, { color: c.text }]}>{item.to}</Text>
            <Text style={[styles.state, { color: tone(item.state, c) }]}>{LABELS[item.state]}</Text>
          </View>
          <Text style={{ color: c.muted }} numberOfLines={3}>
            {item.body}
          </Text>
          <Text style={[styles.meta, { color: c.muted }]}>
            {new Date(item.updatedAt).toLocaleString('sl-SI')}
            {item.attempt > 1 ? ` · poskus ${item.attempt}` : ''}
            {item.errorCode ? ` · ${item.errorCode}` : ''}
          </Text>
        </View>
      )}
    />
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 10 },
  item: { borderWidth: 1, borderRadius: 12, padding: 12, gap: 4 },
  head: { flexDirection: 'row', justifyContent: 'space-between' },
  to: { fontSize: 16, fontWeight: '600' },
  state: { fontSize: 14, fontWeight: '600' },
  meta: { fontSize: 12 },
});
