import { Suspense, lazy, useEffect, useState } from "react";
import { api } from "./api/client";
import { sampleWatchlist } from "./api/sample";
import { Skeleton } from "./components/ui";
import { Sidebar } from "./layout/Sidebar";
import { useRoute, type Route } from "./lib/router";
import { useApi } from "./lib/useApi";
import { Accuracy } from "./pages/Accuracy";
import { Agents } from "./pages/Agents";
import { GlobalIndicators } from "./pages/GlobalIndicators";
import { Insight } from "./pages/Insight";
import { ModelCheck } from "./pages/ModelCheck";
import { News } from "./pages/News";
import { Overview } from "./pages/Overview";
import { Trading } from "./pages/Trading";
import { Status } from "./pages/Status";

// 차트 라이브러리는 종목 화면에서만 쓰므로 그 화면을 열 때 불러온다.
const Instrument = lazy(() => import("./pages/Instrument").then((m) => ({ default: m.Instrument })));

const TITLES: Record<Route["page"], string> = {
  overview: "시장 개요",
  global: "글로벌 지표",
  instrument: "종목 · 차트",
  news: "뉴스 · 호재/악재",
  insight: "정세 · 테마",
  accuracy: "적중률",
  modelCheck: "모델 확인",
  agents: "에이전트",
  trading: "자동매매 (모의)",
  status: "상태",
};

export function App() {
  const route = useRoute();
  const [watchlistVersion, setWatchlistVersion] = useState(0);
  // 사이드바와 종목 화면이 같은 관심 종목을 보므로 한 번만 읽는다.
  const watchlist = useApi(() => api.watchlist(), () => sampleWatchlist(), [watchlistVersion], 5 * 60_000);

  useEffect(() => {
    document.title = `${TITLES[route.page]} · T-Raider`;
    window.scrollTo(0, 0);
  }, [route.page]);

  return (
    <div className="shell">
      <a className="skip" href="#main" onClick={(e) => {
        e.preventDefault();
        document.getElementById("main")?.focus();
      }}>
        본문으로 건너뛰기
      </a>
      <Sidebar route={route} watchlist={watchlist} />
      <main className="main" id="main" tabIndex={-1}>
        {route.page === "overview" ? <Overview /> : null}
        {route.page === "global" ? <GlobalIndicators /> : null}
        {route.page === "instrument" ? (
          <Suspense fallback={<Skeleton height={420} />}>
            <Instrument symbol={route.symbol} watchlist={watchlist} onWatchlistChange={() => setWatchlistVersion((v) => v + 1)} />
          </Suspense>
        ) : null}
        {route.page === "news" ? <News /> : null}
        {route.page === "insight" ? <Insight /> : null}
        {route.page === "accuracy" ? <Accuracy /> : null}
        {route.page === "modelCheck" ? <ModelCheck /> : null}
        {route.page === "agents" ? <Agents /> : null}
        {route.page === "trading" ? <Trading watchlist={watchlist} /> : null}
        {route.page === "status" ? <Status /> : null}
      </main>
    </div>
  );
}
