// Lokalni Expo modul (Kotlin, samo Android): storitev v ospredju, ki pošilja SMS za strežnik Moj SMS.
import { requireNativeModule } from 'expo';

export type GatewayState = {
  paired: boolean;
  serverUrl: string | null;
  deviceName: string | null;
  companyName: string | null;
  /** Uporabnik je pošiljanje vklopil */
  wantRunning: boolean;
  /** Storitev trenutno teče */
  running: boolean;
  /** Naprava je na strežniku vklopljena */
  serverEnabled: boolean;
  lastSyncAt: number | null;
  lastError: string | null;
  queued: number;
  sentToday: number;
  ignoringBatteryOptimizations: boolean;
};

export type LocalMessageState =
  | 'pending'
  | 'sending'
  | 'submitted'
  | 'sent'
  | 'delivered'
  | 'failed'
  | 'skipped';

export type LocalMessage = {
  id: string;
  attempt: number;
  to: string;
  body: string;
  state: LocalMessageState;
  errorCode: string | null;
  receivedAt: number;
  updatedAt: number;
  parts: number;
};

export type Sim = {
  slot: number;
  name: string | null;
  carrier: string | null;
  number: string | null;
};

type NativeModule = {
  /** Gradnja dovoli http:// (razvoj ali SMS_ALLOW_HTTP=1) */
  allowsHttp: boolean;
  getState(): GatewayState;
  configure(
    serverUrl: string,
    token: string,
    deviceName: string | null,
    companyName: string | null,
  ): void;
  start(): void;
  stop(): void;
  unpair(): Promise<void>;
  recentMessages(limit: number): LocalMessage[];
  getSims(): Sim[];
  getAppVersion(): string;
  requestIgnoreBatteryOptimizations(): boolean;
  openAppSettings(): void;
};

export default requireNativeModule<NativeModule>('SmsGateway');
