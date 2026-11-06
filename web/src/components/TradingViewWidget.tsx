import { useEffect, useRef } from "react";

const EMBED_BASE = "https://s3.tradingview.com/external-embedding/";

interface Props {
  /** 위젯 스크립트 이름. 예: "embed-widget-mini-symbol-overview.js" */
  script: string;
  /** 위젯 설정. 트레이딩뷰 임베드 스크립트가 자기 태그 안의 JSON을 읽는다. */
  config: Record<string, unknown>;
  title: string;
  className?: string;
}

/**
 * 트레이딩뷰 위젯 하나. 이 인스턴스가 붙을 때 임베드 스크립트를 한 번만 넣고, 떨어질 때 만든 것을 모두 지운다.
 * 위젯 안의 숫자는 트레이딩뷰가 직접 받아 그리며, 이 프로그램은 그 숫자를 꺼내 쓰지 않는다(설계 8절).
 */
export function TradingViewWidget({ script, config, title, className }: Props) {
  const host = useRef<HTMLDivElement>(null);
  // 설정 객체가 렌더마다 새로 만들어져도 내용이 같으면 다시 넣지 않도록 문자열로 비교한다.
  const configJson = JSON.stringify(config);

  useEffect(() => {
    const el = host.current;
    if (!el) return;
    // 한 박자 늦춰 넣는다. React 개발 모드(StrictMode)는 붙였다 떼었다 다시 붙이는데, 그 사이에 넣은 스크립트는
    // 떼어진 뒤에 실행되어 오류를 낸다. 타이머를 정리 함수에서 취소하므로 실제로는 마지막 한 번만 들어간다.
    const timer = window.setTimeout(() => {
      const target = document.createElement("div");
      target.className = "tradingview-widget-container__widget";
      const tag = document.createElement("script");
      tag.type = "text/javascript";
      tag.src = `${EMBED_BASE}${script}`;
      tag.async = true;
      tag.text = configJson;
      el.append(target, tag);
    }, 0);

    return () => {
      window.clearTimeout(timer);
      el.replaceChildren();
    };
  }, [script, configJson]);

  return <div ref={host} className={`tradingview-widget-container tv${className ? ` ${className}` : ""}`} role="figure" aria-label={title} />;
}
