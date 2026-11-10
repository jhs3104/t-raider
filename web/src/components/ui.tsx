import type { ReactNode } from "react";
import { disconnectedLabel, type Disconnection } from "../lib/apiState";
import { formatDateTime } from "../lib/format";

export function SampleBadge() {
  return (
    <span className="badge-sample" role="status" title="서버에 연결하지 못해 예시 데이터를 보여 줍니다. 실제 시세·판정이 아닙니다.">
      예시 데이터
    </span>
  );
}

/** 서버 연결이 끊겨 마지막으로 받은 실제 데이터를 그대로 보여 주는 중. 예시 데이터로 바꾸지 않는다. */
export function DisconnectedBadge({ lastLoadedAt }: Disconnection) {
  return (
    <span className="badge-sample badge-sample--stale num" role="status" title="서버에 연결하지 못했습니다. 마지막으로 받은 실제 데이터를 그대로 보여 주며, 다시 연결되면 저절로 갱신합니다.">
      {disconnectedLabel(lastLoadedAt)}
    </span>
  );
}

interface PageHeadProps {
  title: string;
  /** 이 화면 데이터의 기준 시각. */
  asOf?: string | Date | null;
  asOfLabel?: string;
  sample?: boolean;
  /** 서버 연결이 끊긴 데이터가 있으면 그 마지막 갱신 시각. */
  disconnected?: Disconnection | null;
  loading?: boolean;
  onRefresh?: () => void;
  children?: ReactNode;
}

export function PageHead({ title, asOf, asOfLabel = "기준", sample, disconnected, loading, onRefresh, children }: PageHeadProps) {
  return (
    <header className="page-head">
      <h1>{title}</h1>
      {asOf ? (
        <span className="page-head__meta num">
          {formatDateTime(asOf)} {asOfLabel}
        </span>
      ) : null}
      {sample ? <SampleBadge /> : null}
      {disconnected ? <DisconnectedBadge lastLoadedAt={disconnected.lastLoadedAt} /> : null}
      <div className="page-head__tools">
        {children}
        {onRefresh ? (
          <button type="button" className="btn" onClick={onRefresh} aria-busy={loading || undefined} disabled={loading}>
            <RefreshIcon />
            새로고침
          </button>
        ) : null}
      </div>
    </header>
  );
}

function RefreshIcon() {
  return (
    <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M13.5 8a5.5 5.5 0 1 1-1.6-3.9" />
      <path d="M13.5 2.5v3h-3" />
    </svg>
  );
}

interface PanelProps {
  title: string;
  meta?: ReactNode;
  aside?: ReactNode;
  children: ReactNode;
  className?: string;
}

export function Panel({ title, meta, aside, children, className }: PanelProps) {
  const id = `panel-${title.replace(/\s+/g, "-")}`;
  return (
    <section className={`panel${className ? ` ${className}` : ""}`} aria-labelledby={id}>
      <div className="panel__head">
        <h2 id={id}>{title}</h2>
        {meta ? <span className="panel__meta num">{meta}</span> : null}
        {aside ? <span className="panel__aside">{aside}</span> : null}
      </div>
      {children}
    </section>
  );
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="empty">
      <strong>{title}</strong>
      {children}
    </div>
  );
}

export function ErrorBox({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div className="error-box" role="alert">
      불러오지 못했습니다: {message}{" "}
      {onRetry ? (
        <button type="button" className="btn" onClick={onRetry} style={{ marginLeft: 8 }}>
          다시 시도
        </button>
      ) : null}
    </div>
  );
}

export function Skeleton({ height, width = "100%" }: { height: number; width?: number | string }) {
  return <div className="skeleton" style={{ height, width }} aria-hidden="true" />;
}

interface Option<T extends string | number> {
  value: T;
  label: string;
  /** 선택할 수 없는 항목. 이유는 title로 보인다. */
  disabled?: boolean;
  title?: string;
}

/** 하나만 고르는 칩 묶음(필터). 화살표 키 대신 Tab으로 오가는 단순한 단추 묶음이다. */
export function ChipGroup<T extends string | number>({
  label,
  options,
  value,
  onChange,
  hideLabel,
}: {
  label: string;
  options: Option<T>[];
  value: T;
  onChange: (v: T) => void;
  hideLabel?: boolean;
}) {
  return (
    <div className="chip-group" role="group" aria-label={label}>
      {hideLabel ? null : <span className="chip-group__label">{label}</span>}
      <div className="chips">
        {options.map((o) => (
          <button key={String(o.value)} type="button" className="chip-btn" aria-pressed={o.value === value} onClick={() => onChange(o.value)}>
            {o.label}
          </button>
        ))}
      </div>
    </div>
  );
}

export function Segmented<T extends string | number>({ label, options, value, onChange }: { label: string; options: Option<T>[]; value: T; onChange: (v: T) => void }) {
  const enabled = options.filter((o) => !o.disabled);
  return (
    <div className="segmented" role="radiogroup" aria-label={label}>
      {options.map((o) => (
        <button
          key={String(o.value)}
          type="button"
          role="radio"
          aria-checked={o.value === value}
          aria-disabled={o.disabled || undefined}
          disabled={o.disabled}
          title={o.title}
          tabIndex={o.value === value ? 0 : -1}
          onClick={() => onChange(o.value)}
          onKeyDown={(e) => {
            if (e.key !== "ArrowRight" && e.key !== "ArrowLeft") return;
            e.preventDefault();
            const i = enabled.findIndex((x) => x.value === value);
            const next = enabled[(i + (e.key === "ArrowRight" ? 1 : enabled.length - 1)) % enabled.length]!;
            onChange(next.value);
            const group = e.currentTarget.parentElement;
            requestAnimationFrame(() => group?.querySelector<HTMLButtonElement>('[aria-checked="true"]')?.focus());
          }}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}

export function Toggle({ label, checked, onChange }: { label: string; checked: boolean; onChange: (v: boolean) => void }) {
  return (
    <label className="switch">
      <input type="checkbox" role="switch" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      {label}
    </label>
  );
}
