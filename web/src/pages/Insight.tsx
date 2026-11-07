import { useState } from "react";
import { ApiError, ApiUnreachable, api } from "../api/client";
import { sampleBriefings, sampleThemeCandidates, sampleThemes } from "../api/sample";
import { Empty, ErrorBox, PageHead, Panel, Skeleton } from "../components/ui";
import { formatClock, formatShortDateTime } from "../lib/format";
import { useApi } from "../lib/useApi";
import { combineDisconnected } from "../lib/apiState";
import { BriefingItem, ThemeTable } from "./Overview";

export function Insight() {
  const briefings = useApi(() => api.briefings(), () => sampleBriefings(), [], 10 * 60_000);
  const themes = useApi(() => api.themes(), () => sampleThemes(), [], 10 * 60_000);
  const [candidateVersion, setCandidateVersion] = useState(0);
  const candidates = useApi(() => api.themeCandidates(), () => sampleThemeCandidates(), [candidateVersion]);
  const sample = briefings.sample || themes.sample || candidates.sample;
  const reload = () => {
    briefings.reload();
    themes.reload();
    candidates.reload();
  };
  const latest = (briefings.data ?? []).reduce<string | null>((acc, b) => (!acc || b.generatedAt > acc ? b.generatedAt : acc), null);

  return (
    <>
      <PageHead
        title="정세 · 테마"
        asOf={briefings.loadedAt}
        asOfLabel="불러옴"
        sample={sample}
        disconnected={combineDisconnected([briefings, themes, candidates])}
        loading={briefings.loading || themes.loading}
        onRefresh={reload}
      />
      <div className="grid-2">
        <Panel title="국제 정세" meta={latest ? `${formatShortDateTime(latest)} 정리` : undefined}>
          {briefings.error ? <ErrorBox message={briefings.error} onRetry={briefings.reload} /> : null}
          {briefings.loading && !briefings.data ? (
            <Skeleton height={240} />
          ) : (briefings.data ?? []).length === 0 ? (
            briefings.error ? null : <Empty title="아직 정리된 정세가 없습니다">시장 키워드(금리, 환율, 유가, 관세, 전쟁 등) 기사가 모이면 로컬 LLM이 몇 시간마다, 그리고 기계가 켜질 때 정리합니다.</Empty>
          ) : (
            <ul className="brief-list">
              {briefings.data!.map((b) => (
                <BriefingItem key={b.category} b={b} full />
              ))}
            </ul>
          )}
          <p className="source-note news-foot">요약 문장은 로컬 LLM이 기사 제목·요약을 읽고 쓴 것입니다. 국내·미국 영향 방향도 같은 모델의 판단입니다.</p>
        </Panel>

        <div style={{ display: "grid", gap: "var(--s3)" }}>
          <Panel title="테마" meta={themes.loadedAt ? `최근 7일 · ${formatClock(themes.loadedAt)} 불러옴` : undefined}>
            {themes.error ? <ErrorBox message={themes.error} onRetry={themes.reload} /> : null}
            {themes.loading && !themes.data ? (
              <Skeleton height={200} />
            ) : (themes.data ?? []).length === 0 ? (
              themes.error ? null : <Empty title="등록된 테마가 없습니다">테마 목록은 설정 파일에서 관리합니다.</Empty>
            ) : (
              <ThemeTable themes={themes.data!} showSymbols />
            )}
            <p className="source-note news-foot">지난주 대비 = 최근 7일 기사 수를 그 전 7일과 비교한 증가율. 호재 비율 = 테마 기사 중 호재 판정 비율.</p>
          </Panel>

          <Panel title="테마 후보" meta={candidates.loadedAt ? `${formatClock(candidates.loadedAt)} 불러옴` : undefined}>
            {candidates.error ? <ErrorBox message={candidates.error} onRetry={candidates.reload} /> : null}
            {(candidates.data ?? []).length === 0 ? (
              candidates.error ? null : <Empty title="제안된 테마 후보가 없습니다">목록에 없는 새 테마가 기사에 보이면 로컬 LLM이 후보로 제안합니다. 승인해야 테마가 됩니다.</Empty>
            ) : (
              <table className="table">
                <thead>
                  <tr>
                    <th scope="col">후보</th>
                    <th scope="col" className="r">
                      기사
                    </th>
                    <th scope="col">처음 보임</th>
                    <th scope="col">상태</th>
                    <th scope="col">
                      <span className="sr-only">승인</span>
                    </th>
                  </tr>
                </thead>
                <tbody>
                  {candidates.data!.map((c) => (
                    <tr key={c.name}>
                      <td>{c.name}</td>
                      <td className="r num">{c.articleCount}건</td>
                      <td className="num muted">{formatShortDateTime(c.firstSeenAt)}</td>
                      <td className="muted">{c.status === "PROPOSED" ? "제안됨" : c.status === "APPROVED" ? "승인됨" : c.status}</td>
                      <td className="r">
                        {c.status === "PROPOSED" ? <ApproveButton name={c.name} disabled={candidates.sample} onDone={() => setCandidateVersion((v) => v + 1)} /> : null}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </Panel>
        </div>
      </div>
    </>
  );
}

function ApproveButton({ name, disabled, onDone }: { name: string; disabled: boolean; onDone: () => void }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  return (
    <span className="chips" style={{ justifyContent: "flex-end", alignItems: "center" }}>
      {error ? <span className="flag">{error}</span> : null}
      <button
        type="button"
        className="btn btn--primary"
        disabled={disabled || busy}
        title={disabled ? "서버에 연결되면 승인할 수 있습니다" : `${name}을(를) 테마 목록에 넣습니다`}
        onClick={async () => {
          setBusy(true);
          setError(null);
          try {
            await api.approveThemeCandidate(name);
            onDone();
          } catch (e) {
            setError(e instanceof ApiUnreachable ? "서버 연결 안 됨" : e instanceof ApiError ? e.message : "실패");
          } finally {
            setBusy(false);
          }
        }}
      >
        승인
      </button>
    </span>
  );
}
