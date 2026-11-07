import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { ApiError, ApiUnreachable, lastServerDataAt } from "../api/client";
import { initialDataState, reduceData, type DataEvent, type DataState } from "./apiState";

export type ApiState<T> = Omit<DataState<T>, "key"> & { reload: () => void };

/**
 * 화면 데이터 읽기. 상태 규칙은 `apiState.ts`의 reduceData에 있다.
 * - 서버에 닿지 못했을 때: 이 탭에서 서버가 한 번도 답하지 않았으면 `fallback`(예시 데이터)과 sample=true,
 *   답한 적이 있으면 마지막 실제 데이터를 그대로 두고 disconnected=true(같은 조건의 데이터가 없으면 연결 오류).
 * - 서버가 오류를 답하면(400 등) 예시 데이터로 덮지 않고 오류 문구를 보인다.
 * `refreshMs`를 주면 그 간격으로 다시 읽는다.
 */
export function useApi<T>(load: () => Promise<T>, fallback: () => T, deps: unknown[], refreshMs?: number): ApiState<T> {
  const [state, setState] = useState<DataState<T>>(initialDataState);
  const dispatch = useCallback((e: DataEvent<T>) => setState((s) => reduceData(s, e)), []);
  const loadRef = useRef(load);
  const fallbackRef = useRef(fallback);
  loadRef.current = load;
  fallbackRef.current = fallback;
  const [tick, setTick] = useState(0);
  const reload = useCallback(() => setTick((t) => t + 1), []);
  // 조건(deps)이 바뀔 때만 key를 올린다. 같은 조건을 다시 읽을 때(새로 고침, 주기 갱신)는 key가 같다.
  const generation = useRef<{ deps: unknown[] | null; key: number }>({ deps: null, key: 0 });

  useEffect(() => {
    const g = generation.current;
    if (g.deps === null || g.deps.length !== deps.length || g.deps.some((d, i) => !Object.is(d, deps[i]))) {
      g.deps = deps;
      g.key += 1;
    }
    const key = g.key;
    let alive = true;
    dispatch({ type: "start" });
    loadRef
      .current()
      .then((data) => {
        if (alive) dispatch({ type: "loaded", key, data, at: new Date() });
      })
      .catch((e: unknown) => {
        if (!alive) return;
        if (e instanceof ApiUnreachable) {
          dispatch({ type: "unreachable", key, fallback: fallbackRef.current, at: new Date(), sessionLoadedAt: lastServerDataAt() });
        } else {
          dispatch({ type: "failed", message: e instanceof Error ? e.message : "알 수 없는 오류" });
        }
      });
    return () => {
      alive = false;
    };
  }, [...deps, tick]);

  // 보이지 않는 탭은 다시 읽지 않고, 다시 보이면 한 번 읽는다.
  useEffect(() => {
    if (!refreshMs) return;
    const id = window.setInterval(() => {
      if (!document.hidden) reload();
    }, refreshMs);
    const onVisible = () => {
      if (!document.hidden) reload();
    };
    document.addEventListener("visibilitychange", onVisible);
    return () => {
      window.clearInterval(id);
      document.removeEventListener("visibilitychange", onVisible);
    };
  }, [refreshMs, reload]);

  return { ...state, reload };
}

/** 화면을 옮겨도 고른 필터가 남도록 탭 세션 동안 기억하는 상태. */
export function useSessionState<T>(key: string, initial: T): [T, (v: T) => void] {
  const [value, setValue] = useState<T>(() => {
    try {
      const raw = window.sessionStorage.getItem(`t-raider.${key}`);
      return raw == null ? initial : (JSON.parse(raw) as T);
    } catch {
      return initial;
    }
  });
  const set = useCallback(
    (v: T) => {
      setValue(v);
      try {
        window.sessionStorage.setItem(`t-raider.${key}`, JSON.stringify(v));
      } catch {
        // 저장소를 못 쓰면 기억만 하지 않는다.
      }
    },
    [key],
  );
  return [value, set];
}

/** 쓰기 요청의 실패를 화면에 적을 문구로. */
export function describeApiError(e: unknown): string {
  return e instanceof ApiUnreachable ? "서버에 연결하지 못했습니다" : e instanceof ApiError ? e.message : "실패했습니다";
}

/** 버튼 하나가 보내는 쓰기 요청의 진행·실패 상태. run은 성공하면 true. */
export function useAction(): { busy: boolean; error: string | null; run: (fn: () => Promise<unknown>) => Promise<boolean> } {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const run = useCallback(async (fn: () => Promise<unknown>) => {
    setBusy(true);
    setError(null);
    try {
      await fn();
      return true;
    } catch (e) {
      setError(describeApiError(e));
      return false;
    } finally {
      setBusy(false);
    }
  }, []);
  return { busy, error, run };
}

// 상대 시각("10분 전")이 저절로 바뀌도록 모든 화면이 하나의 30초 시계를 나눠 쓴다. 구독자가 없으면 멈춘다.
const NOW_INTERVAL_MS = 30_000;
const nowListeners = new Set<() => void>();
let nowValue = new Date();
let nowTimer: number | undefined;

function subscribeNow(listener: () => void) {
  nowListeners.add(listener);
  if (nowListeners.size === 1) {
    nowValue = new Date();
    nowTimer = window.setInterval(() => {
      nowValue = new Date();
      nowListeners.forEach((l) => l());
    }, NOW_INTERVAL_MS);
  }
  return () => {
    nowListeners.delete(listener);
    if (nowListeners.size === 0) window.clearInterval(nowTimer);
  };
}

export function useNow(): Date {
  return useSyncExternalStore(subscribeNow, () => nowValue);
}
