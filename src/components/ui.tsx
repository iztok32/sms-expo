import type { ReactNode } from 'react';
import {
  ActivityIndicator,
  Pressable,
  StyleSheet,
  Text,
  TextInput,
  View,
  useColorScheme,
} from 'react-native';
import type { TextInputProps } from 'react-native';

const palette = {
  light: {
    background: '#f6f7f8',
    card: '#ffffff',
    text: '#111827',
    muted: '#6b7280',
    border: '#e5e7eb',
    primary: '#059669',
    primaryText: '#ffffff',
    danger: '#dc2626',
    warning: '#b45309',
  },
  dark: {
    background: '#0b0f14',
    card: '#151b23',
    text: '#f3f4f6',
    muted: '#9ca3af',
    border: '#273040',
    primary: '#10b981',
    primaryText: '#04130d',
    danger: '#f87171',
    warning: '#fbbf24',
  },
};

export type Colors = (typeof palette)['light'];

export function useColors(): Colors {
  return palette[useColorScheme() === 'dark' ? 'dark' : 'light'];
}

export function Card({ title, children }: { title?: string; children: ReactNode }) {
  const c = useColors();

  return (
    <View style={[styles.card, { backgroundColor: c.card, borderColor: c.border }]}>
      {title && <Text style={[styles.cardTitle, { color: c.muted }]}>{title}</Text>}
      {children}
    </View>
  );
}

export function Row({ label, value, tone }: { label: string; value: ReactNode; tone?: 'danger' | 'warning' }) {
  const c = useColors();

  return (
    <View style={styles.row}>
      <Text style={[styles.rowLabel, { color: c.muted }]}>{label}</Text>
      <Text style={[styles.rowValue, { color: tone ? c[tone] : c.text }]}>{value}</Text>
    </View>
  );
}

export function Button({
  title,
  onPress,
  variant = 'primary',
  loading = false,
  disabled = false,
}: {
  title: string;
  onPress: () => void;
  variant?: 'primary' | 'outline' | 'danger';
  loading?: boolean;
  disabled?: boolean;
}) {
  const c = useColors();
  const filled = variant === 'primary';
  const color = variant === 'danger' ? c.danger : filled ? c.primaryText : c.text;

  return (
    <Pressable
      accessibilityRole="button"
      disabled={disabled || loading}
      onPress={onPress}
      style={({ pressed }) => [
        styles.button,
        filled
          ? { backgroundColor: c.primary }
          : { borderColor: variant === 'danger' ? c.danger : c.border, borderWidth: 1 },
        (pressed || disabled) && { opacity: 0.6 },
      ]}>
      {loading ? <ActivityIndicator color={color} /> : <Text style={[styles.buttonText, { color }]}>{title}</Text>}
    </Pressable>
  );
}

export function Field({ label, ...props }: TextInputProps & { label: string }) {
  const c = useColors();

  return (
    <View style={styles.field}>
      <Text style={[styles.fieldLabel, { color: c.text }]}>{label}</Text>
      <TextInput
        placeholderTextColor={c.muted}
        style={[styles.input, { color: c.text, borderColor: c.border, backgroundColor: c.card }]}
        {...props}
      />
    </View>
  );
}

export function Muted({ children }: { children: ReactNode }) {
  const c = useColors();

  return <Text style={[styles.muted, { color: c.muted }]}>{children}</Text>;
}

export function ErrorText({ children }: { children: ReactNode }) {
  const c = useColors();

  return <Text style={[styles.muted, { color: c.danger }]}>{children}</Text>;
}

const styles = StyleSheet.create({
  card: { borderRadius: 14, borderWidth: 1, padding: 16, gap: 10 },
  cardTitle: { fontSize: 13, fontWeight: '600', textTransform: 'uppercase', letterSpacing: 0.5 },
  row: { flexDirection: 'row', justifyContent: 'space-between', gap: 12 },
  rowLabel: { fontSize: 15 },
  rowValue: { fontSize: 15, fontWeight: '500', flexShrink: 1, textAlign: 'right' },
  button: { minHeight: 48, borderRadius: 12, alignItems: 'center', justifyContent: 'center', paddingHorizontal: 16 },
  buttonText: { fontSize: 16, fontWeight: '600' },
  field: { gap: 6 },
  fieldLabel: { fontSize: 15, fontWeight: '500' },
  input: { borderWidth: 1, borderRadius: 10, paddingHorizontal: 12, minHeight: 48, fontSize: 16 },
  muted: { fontSize: 14, lineHeight: 20 },
});
