import { useCallback, useEffect, useRef, useState } from "react";
import { ApiUnreachable, lastServerDataAt } from "../api/client";
import { combineDisconnected, initialDataState, reduceData, type DataEvent, type DataState, type Disconnection } from "./apiState";

export interface ApiState<T> {
  data: T | null;
  /** 이 탭에서 서버가 한 번도 답하지 않아 예시 데이터를 보여 주는 중. */
  sample: boolean;
  /** 서버에 닿지 못했다. data가 있으면 마지막으로 받은 실제 데이터다. */
  disconnected: boolean;
  error: string | null;
  loading: boolean;
  /** 지금 보이는 데이터를 받은 시각. 연결이 끊겼으면 마지막으로 실제 데이터를 받은 시각. */
  loadedAt: Date | null;
  reload: () => void;
}

/** 페이지 머리에 붙일 연결 끊김 표시. 하나라도 끊겼으면 가장 오래된 마지막 갱신 시각, 아니면 null. */
export function disconnectedOf(...states: Pick<ApiState<unknown>, "disconnected" | "loadedAt">[]): Disconnection | null {
  return combineDisconnected(states);
}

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
