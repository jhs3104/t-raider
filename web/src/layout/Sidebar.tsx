import { useSyncExternalStore } from "react";
import { connectionStore, lastServerDataAt } from "../api/client";
import type { WatchlistItem } from "../api/types";
import { formatClock } from "../lib/format";
import { href, type Route } from "../lib/router";
import type { ApiState } from "../lib/useApi";

const NAV: { page: Route["page"]; label: string; to: string }[] = [
  { page: "overview", label: "시장 개요", to: href.overview },
  { page: "global", label: "글로벌 지표", to: href.global },
  { page: "instrument", label: "종목 · 차트", to: href.instrument() },
  { page: "news", label: "뉴스 · 호재/악재", to: href.news },
  { page: "insight", label: "정세 · 테마", to: href.insight },
  { page: "accuracy", label: "적중률", to: href.accuracy },
  { page: "modelCheck", label: "모델 확인", to: href.modelCheck },
  { page: "agents", label: "에이전트", to: href.agents },
  { page: "trading", label: "자동매매 (모의)", to: href.trading },
  { page: "status", label: "상태", to: href.status },
];

/** 왼쪽 고정 메뉴: 화면 이동, 보유 종목, 관심 종목, 서버 연결 상태. */
export function Sidebar({ route, watchlist }: { route: Route; watchlist: ApiState<WatchlistItem[]> }) {
  const connection = useSyncExternalStore(connectionStore.subscribe, connectionStore.get);
  const current = route.page === "instrument" ? route.symbol : null;

  return (
    <aside className="rail-col" aria-label="메뉴">
      <div className="rail">
        <a className="logo" href={href.overview} aria-label="t-raider 시장 개요">
          t<i>-</i>raider
        </a>
        <nav aria-label="화면">
          <ul className="nav">
            {NAV.map((n) => (
              <li key={n.page}>
                <a href={n.to} aria-current={route.page === n.page ? "page" : undefined}>
                  {n.label}
                </a>
              </li>
            ))}
          </ul>
        </nav>

        <div className="rail__lists">
          <h2 className="rail__label">보유 종목</h2>
          <p className="rail__note" title="토스 계좌의 보유 종목을 화면에 내주는 API가 아직 없습니다. 뉴스의 '보유' 표시는 서버가 따로 계산합니다.">
          보유 종목 API 준비 전
        </p>

          <h2 className="rail__label">관심 종목{watchlist.sample ? " · 예시" : ""}</h2>
          {watchlist.data && watchlist.data.length > 0 ? (
            <ul className="ticks">
              {watchlist.data.map((w) => (
                <li key={w.symbol}>
                  <a className="tick" href={href.instrument(w.symbol)} aria-current={current === w.symbol ? "page" : undefined}>
                    <span className="tick__name">{w.name}</span>
                    <span className="tick__code id">{w.symbol}</span>
                  </a>
                </li>
              ))}
            </ul>
          ) : watchlist.loading ? null : (
            <p className="rail__note">{watchlist.error ? `불러오지 못함: ${watchlist.error}` : "관심 종목이 없습니다. 종목 · 차트 화면에서 추가합니다."}</p>
          )}
        </div>

        <div className="conn" aria-live="polite">
          {connection === "offline" ? (
            <>
              <span className="conn__state">
                <span className="dot dot--off" aria-hidden="true" />
                서버 연결 안 됨
              </span>
              <span>{lastServerDataAt() ? "마지막으로 받은 데이터를 보여 주는 중" : "예시 데이터를 보여 주는 중"}</span>
            </>
          ) : connection === "online" ? (
            <>
              <span className="conn__state">
                <span className="dot dot--on" aria-hidden="true" />
                서버 연결됨
              </span>
              <span className="num">{watchlist.loadedAt ? `관심 종목 ${formatClock(watchlist.loadedAt)} 갱신` : null}</span>
            </>
          ) : (
            <span className="conn__state">
              <span className="dot" aria-hidden="true" />
              연결 확인 중
            </span>
          )}
        </div>
      </div>
    </aside>
  );
}
