import { useCallback, useEffect, useRef, useState } from "react";
import { ApiUnreachable } from "../api/client";

export interface ApiState<T> {
  data: T | null;
  /** 서버에 닿지 못해 예시 데이터를 보여 주는 중. */
  sample: boolean;
  error: string | null;
  loading: boolean;
  /** 마지막으로 데이터를 받은 시각. */
  loadedAt: Date | null;
  reload: () => void;
}

/**
 * 화면 데이터 읽기. 서버에 닿지 못하면 `fallback`(예시 데이터)으로 바꾸고 sample=true로 알린다.
 * 서버가 오류를 답하면(400 등) 예시 데이터로 덮지 않고 오류 문구를 보인다.
 * `refreshMs`를 주면 그 간격으로 다시 읽는다.
 */
export function useApi<T>(load: () => Promise<T>, fallback: () => T, deps: unknown[], refreshMs?: number): ApiState<T> {
  const [state, setState] = useState<Omit<ApiState<T>, "reload">>({
    data: null,
    sample: false,
    error: null,
    loading: true,
    loadedAt: null,
  });
  const loadRef = useRef(load);
  const fallbackRef = useRef(fallback);
  loadRef.current = load;
  fallbackRef.current = fallback;
  const [tick, setTick] = useState(0);
  const reload = useCallback(() => setTick((t) => t + 1), []);

  useEffect(() => {
    let alive = true;
    setState((s) => ({ ...s, loading: true }));
    loadRef
      .current()
      .then((data) => {
        if (alive) setState({ data, sample: false, error: null, loading: false, loadedAt: new Date() });
      })
      .catch((e: unknown) => {
        if (!alive) return;
        if (e instanceof ApiUnreachable) {
          setState({ data: fallbackRef.current(), sample: true, error: null, loading: false, loadedAt: new Date() });
        } else {
          const message = e instanceof Error ? e.message : "알 수 없는 오류";
          setState((s) => ({ ...s, error: message, loading: false }));
        }
      });
    return () => {
      alive = false;
    };
  }, [...deps, tick]);

  useEffect(() => {
    if (!refreshMs) return;
    const id = window.setInterval(reload, refreshMs);
    return () => window.clearInterval(id);
  }, [refreshMs, reload]);

  return { ...state, reload };
}

/** 화면을 옮겨도 고른 필터가 남도록 탭 세션 동안 기억하는 상태. */
export function useSessionState<T>(key: string, initial: T): [T, (v: T) => void] {
  const [value, setValue] = useState<T>(() => {
    try {
      const raw = window.sessionStorage.getItem(`t-raid.${key}`);
      return raw == null ? initial : (JSON.parse(raw) as T);
    } catch {
      return initial;
    }
  });
  const set = useCallback(
    (v: T) => {
      setValue(v);
      try {
        window.sessionStorage.setItem(`t-raid.${key}`, JSON.stringify(v));
      } catch {
        // 저장소를 못 쓰면 기억만 하지 않는다.
      }
    },
    [key],
  );
  return [value, set];
}

/** 상대 시각("10분 전")이 저절로 바뀌도록 분마다 다시 그린다. */
export function useNow(intervalMs = 30_000): Date {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const id = window.setInterval(() => setNow(new Date()), intervalMs);
    return () => window.clearInterval(id);
  }, [intervalMs]);
  return now;
}
