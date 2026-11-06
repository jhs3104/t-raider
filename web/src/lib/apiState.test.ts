import { describe, expect, it } from "vitest";
import { combineDisconnected, disconnectedLabel, initialDataState, reduceData, UNREACHABLE_MESSAGE, type DataState } from "./apiState";

const real = { rows: ["real"] };
const sample = { rows: ["sample"] };
const t1 = new Date("2026-11-07T00:10:00Z"); // 09:10 KST
const t2 = new Date("2026-11-07T00:11:00Z");

function loaded(key = 1): DataState<typeof real> {
  return reduceData(initialDataState<typeof real>(), { type: "loaded", key, data: real, at: t1 });
}

describe("reduceData", () => {
  it("shows sample data when the server has never answered in this page session", () => {
    const s = reduceData(initialDataState<typeof real>(), { type: "unreachable", key: 1, fallback: () => sample, at: t1, sessionLoadedAt: null });
    expect(s.data).toBe(sample);
    expect(s.sample).toBe(true);
    expect(s.disconnected).toBe(false);
    expect(s.error).toBeNull();
  });

  it("keeps the last good data and flags the disconnection on a transient failure", () => {
    const refreshing = reduceData(loaded(), { type: "start" });
    expect(refreshing.loading).toBe(true);
    const s = reduceData(refreshing, { type: "unreachable", key: 1, fallback: () => sample, at: t2, sessionLoadedAt: t1 });
    expect(s.data).toBe(real);
    expect(s.sample).toBe(false);
    expect(s.disconnected).toBe(true);
    expect(s.loading).toBe(false);
    expect(s.loadedAt).toBe(t1);
    expect(s.error).toBeNull();
  });

  it("never swaps to sample data once real data has loaded anywhere in the session", () => {
    // 필터를 바꿔(key 2) 아직 이 요청의 실제 데이터는 없지만, 다른 화면에서 서버가 답한 적이 있다.
    const s = reduceData(loaded(1), { type: "unreachable", key: 2, fallback: () => sample, at: t2, sessionLoadedAt: t1 });
    expect(s.data).toBeNull();
    expect(s.sample).toBe(false);
    expect(s.disconnected).toBe(true);
    expect(s.error).toBe(UNREACHABLE_MESSAGE);
    expect(s.loadedAt).toBe(t1);
  });

  it("clears the disconnection when data arrives again", () => {
    const down = reduceData(loaded(), { type: "unreachable", key: 1, fallback: () => sample, at: t2, sessionLoadedAt: t1 });
    const back = reduceData(down, { type: "loaded", key: 1, data: { rows: ["new"] }, at: t2 });
    expect(back.disconnected).toBe(false);
    expect(back.sample).toBe(false);
    expect(back.loadedAt).toBe(t2);
    expect(back.data).toEqual({ rows: ["new"] });
  });

  it("keeps data on a server error answer and is not a disconnection", () => {
    const s = reduceData(loaded(), { type: "failed", message: "잘못된 요청" });
    expect(s.data).toBe(real);
    expect(s.error).toBe("잘못된 요청");
    expect(s.disconnected).toBe(false);
  });
});

describe("disconnectedLabel", () => {
  it("names the last update time in KST", () => {
    expect(disconnectedLabel(t1)).toBe("연결 끊김 · 마지막 갱신 09:10");
  });

  it("falls back to a bare label without a time", () => {
    expect(disconnectedLabel(null)).toBe("연결 끊김");
  });
});

describe("combineDisconnected", () => {
  it("is null while every source is connected", () => {
    expect(combineDisconnected([{ disconnected: false, loadedAt: t1 }])).toBeNull();
  });

  it("reports the oldest last update among disconnected sources", () => {
    expect(
      combineDisconnected([
        { disconnected: true, loadedAt: t2 },
        { disconnected: false, loadedAt: new Date("2026-11-07T00:00:00Z") },
        { disconnected: true, loadedAt: t1 },
      ]),
    ).toEqual({ lastLoadedAt: t1 });
  });
});
