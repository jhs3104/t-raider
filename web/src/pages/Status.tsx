import { api } from "../api/client";
import { sampleStatus } from "../api/sample";
import { Empty, ErrorBox, PageHead, Panel, Skeleton } from "../components/ui";
import { cssPercent, formatClock, formatNumber, formatRelativeTime, formatShortDateTime } from "../lib/format";
import { useApi, useNow } from "../lib/useApi";
import { combineDisconnected } from "../lib/apiState";

export function Status() {
  const now = useNow();
  const status = useApi(() => api.status(), () => sampleStatus(), [], 60_000);
  const d = status.data;
  const updated = status.loadedAt ? `${formatClock(status.loadedAt)} 갱신` : undefined;

  return (
    <>
      <PageHead title="상태" asOf={status.loadedAt} asOfLabel="불러옴" sample={status.sample} disconnected={combineDisconnected([status])} loading={status.loading} onRefresh={status.reload} />
      {status.error ? <ErrorBox message={status.error} onRetry={status.reload} /> : null}
      {status.loading && !d ? (
        <Skeleton height={320} />
      ) : d ? (
        <>
          <div className="grid-2">
            <Panel title="출처" meta={updated}>
              <table className="table">
                <thead>
                  <tr>
                    <th scope="col">출처</th>
                    <th scope="col">설정</th>
                    <th scope="col">마지막 수집</th>
                    <th scope="col">마지막 오류</th>
                  </tr>
                </thead>
                <tbody>
                  {d.sources.map((s) => (
                    <tr key={s.name} className={s.configured ? undefined : "is-quiet"}>
                      <td>{s.name}</td>
                      <td>
                        <span className="state">
                          <span className={`dot${s.configured ? " dot--on" : ""}`} aria-hidden="true" />
                          {s.configured ? "설정됨" : "출처 미설정"}
                        </span>
                      </td>
                      <td className="num">{s.lastSuccessAt ? <span title={formatShortDateTime(s.lastSuccessAt)}>{formatRelativeTime(s.lastSuccessAt, now)}</span> : <span className="muted">기록 없음</span>}</td>
                      <td>{s.lastError ? <span className="flag">{s.lastError}</span> : <span className="muted">—</span>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
              <p className="source-note news-foot">
                키가 비어 있는 출처는 꺼진 채로 앱이 돕니다. 마지막 수집 시각은 한투 뉴스 · 연합뉴스 · DART · SEC EDGAR만 기록합니다. 오류 기록은 아직 저장하지 않습니다.
              </p>
            </Panel>

            <Panel title="판정 모델 호출" meta={updated}>
              {d.models.length === 0 ? (
                <Empty title="켜진 판정 모델이 없습니다">판정 모델 접속 주소와 키를 설정하면 여기에 나옵니다.</Empty>
              ) : (
                <table className="table">
                  <thead>
                    <tr>
                      <th scope="col">판정 모델</th>
                      <th scope="col">사용</th>
                      <th scope="col" className="r">
                        이번 달 호출
                      </th>
                      <th scope="col" className="r">
                        월 한도
                      </th>
                      <th scope="col" style={{ width: "28%" }}>
                        <span className="sr-only">한도 사용량</span>
                      </th>
                    </tr>
                  </thead>
                  <tbody>
                    {d.models.map((m) => {
                      const used = m.limit ? Math.min(1, m.callsThisMonth / m.limit) : null;
                      return (
                        <tr key={m.modelId} className={m.enabled ? undefined : "is-quiet"}>
                          <td className="id">{m.modelId}</td>
                          <td>{m.enabled ? "켜짐" : "꺼짐"}</td>
                          <td className="r num">{formatNumber(m.callsThisMonth)}</td>
                          <td className="r num">{m.limit == null ? <span className="muted">없음</span> : formatNumber(m.limit)}</td>
                          <td style={{ verticalAlign: "middle" }}>
                            {used == null ? null : (
                              <div className="meter" role="img" aria-label={`한도의 ${Math.round(used * 100)}% 사용`}>
                                <i style={{ width: cssPercent(used), background: used >= 0.9 ? "var(--warn)" : undefined }} />
                              </div>
                            )}
                          </td>
                        </tr>
                      );
                    })}
                  </tbody>
                </table>
              )}
              <p className="source-note news-foot">이번 달은 한국 시간 기준입니다. 한도가 있는 모델은 한도에 닿으면 판정을 건너뜁니다.</p>
            </Panel>
          </div>

          <Panel title="수집 구간 누락" meta={`최근 ${d.gaps.length}건 · ${updated ?? ""}`}>
            {d.gaps.length === 0 ? (
              <Empty title="기록된 누락 구간이 없습니다">기계가 꺼져 있던 동안의 뉴스는 켜질 때 따라잡습니다. 검색 결과 상한 때문에 일부를 넘겨 보지 못한 구간이 생기면 여기에 남습니다.</Empty>
            ) : (
              <div className="table-wrap">
                <table className="table">
                  <thead>
                    <tr>
                      <th scope="col">출처</th>
                      <th scope="col">수집 대상</th>
                      <th scope="col">구간</th>
                      <th scope="col">사유</th>
                    </tr>
                  </thead>
                  <tbody>
                    {d.gaps.map((g, i) => (
                      <tr key={`${g.source}-${g.query}-${g.from}-${i}`}>
                        <td>{g.source}</td>
                        <td>{g.query ?? <span className="muted">전체</span>}</td>
                        <td className="num" style={{ whiteSpace: "nowrap" }}>
                          {formatShortDateTime(g.from)} ~ {formatShortDateTime(g.to)}
                        </td>
                        <td>{g.reason}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </Panel>
        </>
      ) : null}
    </>
  );
}
