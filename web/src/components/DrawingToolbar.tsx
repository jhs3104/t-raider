import { useEffect } from "react";
import type { Drawing } from "../api/types";
import { formatNumber } from "../lib/format";
import { DRAWING_KIND_LABEL, type DrawingTool } from "../lib/levels";

interface Props {
  tool: DrawingTool | null;
  onTool: (t: DrawingTool | null) => void;
  showAuto: boolean;
  onShowAuto: (v: boolean) => void;
  drawings: Drawing[];
  onRemove: (id: string) => void;
  onClear: () => void;
  market: "KR" | "US";
  /** 서버가 없어 저장할 수 없을 때 이유. 있으면 그리기 버튼을 막는다. */
  disabledReason?: string | null;
  busy?: boolean;
  error?: string | null;
}

/** 차트 위 도구 모음: 자동 선 켜기, 수평선·추세선 그리기, 지우기. Escape로 그리기를 취소한다. */
export function DrawingToolbar({ tool, onTool, showAuto, onShowAuto, drawings, onRemove, onClear, market, disabledReason, busy, error }: Props) {
  useEffect(() => {
    if (!tool) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onTool(null);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [tool, onTool]);

  const disabled = !!disabledReason;
  const pick = (t: DrawingTool) => onTool(tool === t ? null : t);
  return (
    <div className="drawing-tools">
      <div className="chips" role="group" aria-label="차트 선" aria-describedby="drawing-hint">
        <button type="button" className="chip-btn" aria-pressed={showAuto} onClick={() => onShowAuto(!showAuto)}>
          자동 선
        </button>
        <button type="button" className="chip-btn" aria-pressed={tool === "horizontal"} disabled={disabled} onClick={() => pick("horizontal")}>
          수평선
        </button>
        <button type="button" className="chip-btn" aria-pressed={tool === "trend"} disabled={disabled} onClick={() => pick("trend")}>
          추세선
        </button>
        <button type="button" className="chip-btn" disabled={disabled || busy || drawings.length === 0} onClick={onClear}>
          내 선 모두 지우기
        </button>
      </div>
      <p className="source-note" id="drawing-hint" role="status" aria-live="polite">
        {disabledReason ??
          (tool === "horizontal"
            ? "차트를 누르면 그 가격에 수평선을 긋습니다. Esc로 취소"
            : tool === "trend"
              ? "차트에서 두 점을 차례로 누르면 오른쪽으로 늘어나는 추세선이 생깁니다. Esc로 취소"
              : "")}
      </p>
      {error ? <p className="flag">{error}</p> : null}
      {drawings.length > 0 ? (
        <ul className="drawing-list" aria-label="내가 그은 선">
          <li className="drawing-list__title">내 선</li>
          {drawings.map((d) => (
            <li key={d.id}>
              <i className="legend__swatch" style={{ background: "var(--accent)" }} />
              <span className="num">
                {DRAWING_KIND_LABEL[d.kind]}{" "}
                {d.kind === "HORIZONTAL" && d.price != null
                  ? formatNumber(d.price, market === "KR" ? 0 : 2)
                  : d.from && d.to
                    ? `${formatNumber(d.from.price, market === "KR" ? 0 : 2)} → ${formatNumber(d.to.price, market === "KR" ? 0 : 2)}`
                    : ""}
              </span>
              <button type="button" className="btn drawing-list__remove" aria-label={`${DRAWING_KIND_LABEL[d.kind]} ${d.kind === "HORIZONTAL" && d.price != null ? formatNumber(d.price, market === "KR" ? 0 : 2) : ""} 지우기`} disabled={busy} onClick={() => onRemove(d.id)}>
                ×
              </button>
            </li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}
