import { useSyncExternalStore } from "react";

// 해시 주소(#/news)를 쓴다. 나중에 Spring 앱이 빌드 결과를 정적 파일로 내줄 때 서버 쪽 경로 설정이 필요 없다.

export type Route =
  | { page: "overview" }
  | { page: "global" }
  | { page: "instrument"; symbol: string | null }
  | { page: "news" }
  | { page: "insight" }
  | { page: "accuracy" }
  | { page: "modelCheck" }
  | { page: "agents" }
  | { page: "trading" }
  | { page: "status" };

function parseRoute(hash: string): Route {
  const path = hash.replace(/^#/, "").replace(/\/+$/, "");
  const [, first = "", second] = path.split("/");
  switch (first) {
    case "global":
      return { page: "global" };
    case "instrument":
      return { page: "instrument", symbol: second ? decodeURIComponent(second).toUpperCase() : null };
    case "news":
      return { page: "news" };
    case "insight":
      return { page: "insight" };
    case "accuracy":
      return { page: "accuracy" };
    case "model-check":
      return { page: "modelCheck" };
    case "agents":
      return { page: "agents" };
    case "trading":
      return { page: "trading" };
    case "status":
      return { page: "status" };
    default:
      return { page: "overview" };
  }
}

export const href = {
  overview: "#/",
  global: "#/global",
  instrument: (symbol?: string) => (symbol ? `#/instrument/${encodeURIComponent(symbol)}` : "#/instrument"),
  news: "#/news",
  insight: "#/insight",
  accuracy: "#/accuracy",
  modelCheck: "#/model-check",
  agents: "#/agents",
  trading: "#/trading",
  status: "#/status",
};

function subscribe(cb: () => void) {
  window.addEventListener("hashchange", cb);
  return () => window.removeEventListener("hashchange", cb);
}

export function useRoute(): Route {
  const hash = useSyncExternalStore(subscribe, () => window.location.hash);
  return parseRoute(hash);
}
