import { formatClock } from "./format";

/**
 * 화면 데이터 한 덩어리의 상태. React와 상관없는 순수 함수로 두어 테스트한다.
 *
 * - 서버가 이 탭에서 한 번도 답하지 않았으면 예시 데이터(sample)를 보여 준다.
 * - 한 번이라도 실제 데이터를 받았으면 예시로 바꾸지 않는다. 같은 요청의 데이터가 있으면 그대로 두고
 *   연결 끊김(disconnected)만 알리고, 없으면 연결 오류를 보인다.
 */
export interface DataState<T> {
  data: T | null;
  /** 지금 보이는 data가 예시 데이터다. */
  sample: boolean;
  /** 서버에 닿지 못했다. data가 있으면 마지막으로 받은 실제 데이터다. */
  disconnected: boolean;
  error: string | null;
  loading: boolean;
  /** 지금 보이는 data를 받은 시각. 연결이 끊겼으면 마지막으로 실제 데이터를 받은 시각. */
  loadedAt: Date | null;
  /** data가 어느 요청(조건 묶음)의 결과인지. 조건이 바뀌면 key가 바뀐다. */
  key: number;
}

export type DataEvent<T> =
  | { type: "start" }
  | { type: "loaded"; key: number; data: T; at: Date }
  | {
      type: "unreachable";
      key: number;
      fallback: () => T;
      at: Date;
      /** 이 탭에서 서버가 마지막으로 정상 응답한 시각. 한 번도 없으면 null. */
      sessionLoadedAt: Date | null;
    }
  | { type: "failed"; message: string };

export const UNREACHABLE_MESSAGE = "서버에 연결하지 못했습니다";

export function initialDataState<T>(): DataState<T> {
  return { data: null, sample: false, disconnected: false, error: null, loading: true, loadedAt: null, key: 0 };
}

export function reduceData<T>(s: DataState<T>, e: DataEvent<T>): DataState<T> {
  switch (e.type) {
    case "start":
      return { ...s, loading: true };
    case "loaded":
      return { data: e.data, sample: false, disconnected: false, error: null, loading: false, loadedAt: e.at, key: e.key };
    case "unreachable":
      if (s.data !== null && !s.sample && s.key === e.key) {
        return { ...s, disconnected: true, error: null, loading: false };
      }
      if (e.sessionLoadedAt) {
        return { data: null, sample: false, disconnected: true, error: UNREACHABLE_MESSAGE, loading: false, loadedAt: e.sessionLoadedAt, key: e.key };
      }
      return { data: e.fallback(), sample: true, disconnected: false, error: null, loading: false, loadedAt: e.at, key: e.key };
    case "failed":
      // 서버가 오류로 답했다. 연결은 살아 있고, 보이던 데이터는 그대로 둔다.
      return { ...s, error: e.message, loading: false, disconnected: false };
  }
}

/** "연결 끊김 · 마지막 갱신 09:10" (한국 시간). */
export function disconnectedLabel(lastLoadedAt: Date | null): string {
  return lastLoadedAt ? `연결 끊김 · 마지막 갱신 ${formatClock(lastLoadedAt)}` : "연결 끊김";
}

export interface Disconnection {
  lastLoadedAt: Date | null;
}

/** 여러 데이터 중 하나라도 끊겼으면 가장 오래된 마지막 갱신 시각. 모두 연결돼 있으면 null. */
export function combineDisconnected(states: { disconnected: boolean; loadedAt: Date | null }[]): Disconnection | null {
  const down = states.filter((s) => s.disconnected);
  if (down.length === 0) return null;
  const times = down.map((s) => s.loadedAt).filter((t): t is Date => t !== null);
  const oldest = times.reduce<Date | null>((acc, t) => (acc === null || t < acc ? t : acc), null);
  return { lastLoadedAt: oldest };
}
