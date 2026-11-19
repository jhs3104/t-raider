import { useState, type FormEvent } from "react";
import { api } from "../api/client";
import type { TossCredentialStatus } from "../api/types";
import { sampleStatus } from "../api/sample";
import { Empty, ErrorBox, PageHead, Panel, Skeleton } from "../components/ui";
import { cssPercent, formatClock, formatNumber, formatRelativeTime, formatShortDateTime } from "../lib/format";
import { useAction, useApi, useNow } from "../lib/useApi";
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
      <TossKeyPanel />
    </>
  );
}

const SOURCE_LABEL = { DB: "DB", ENV: "환경변수", NONE: "", DB_UNREADABLE: "DB" } as const;

/** 토스 키 등록. 저장한 값은 다시 보여주지 않고, 끝 4자리만 알려준다. */
function TossKeyPanel() {
  const cred = useApi<TossCredentialStatus>(() => api.tossCredential(), () => ({ configured: false, source: "NONE", clientIdHint: null, updatedAt: null }), [], 5 * 60_000);
  const save = useAction();
  const remove = useAction();
  const [clientId, setClientId] = useState("");
  const [clientSecret, setClientSecret] = useState("");
  const [confirming, setConfirming] = useState(false);
  const d = cred.data;
  const unreadable = d?.source === "DB_UNREADABLE";

  async function submit(e: FormEvent) {
    e.preventDefault();
    const id = clientId;
    const secret = clientSecret;
    setClientId("");
    setClientSecret("");
    if (await save.run(() => api.saveTossCredential(id, secret, unreadable))) cred.reload();
  }

  async function removeKey() {
    setConfirming(false);
    if (await remove.run(() => api.deleteTossCredential())) cred.reload();
  }

  return (
    <Panel title="토스 키" meta="이 기계에서만 바꿀 수 있습니다">
      <p className={unreadable ? "flag" : "state"} role={unreadable ? "alert" : "status"}>
        {unreadable
          ? "저장된 키를 풀 수 없습니다. 키를 다시 등록하세요"
          : d?.configured
          ? `등록됨 · 출처 ${SOURCE_LABEL[d.source]}${d.clientIdHint ? ` · 끝 4자리 ${d.clientIdHint}` : ""}${d.updatedAt ? ` · 변경 ${formatShortDateTime(d.updatedAt)}` : ""}`
          : "등록된 키가 없습니다. 토스 시세와 보유 종목은 꺼진 상태입니다."}
      </p>
      <form onSubmit={submit} autoComplete="off" style={{ display: "flex", gap: 8, flexWrap: "wrap", alignItems: "center", marginTop: 12 }}>
        <label className="sr-only" htmlFor="toss-client-id">
          토스 클라이언트 ID
        </label>
        <input id="toss-client-id" className="field" type="password" autoComplete="off" placeholder="클라이언트 ID" value={clientId} onChange={(e) => setClientId(e.target.value)} style={{ width: 200 }} />
        <label className="sr-only" htmlFor="toss-client-secret">
          토스 클라이언트 시크릿
        </label>
        <input id="toss-client-secret" className="field" type="password" autoComplete="off" placeholder="클라이언트 시크릿" value={clientSecret} onChange={(e) => setClientSecret(e.target.value)} style={{ width: 240 }} />
        <button type="submit" className="btn btn--primary" disabled={save.busy || !clientId.trim() || !clientSecret.trim()}>
          {save.busy ? "확인하는 중" : "저장"}
        </button>
        {d?.source === "DB" || unreadable ? (
          confirming ? (
            <>
              <span>DB의 키를 지울까요? 환경변수 키가 있으면 그것으로 돌아갑니다.</span>
              <button type="button" className="btn btn--primary" onClick={removeKey} disabled={remove.busy}>
                지우기
              </button>
              <button type="button" className="btn" onClick={() => setConfirming(false)}>
                취소
              </button>
            </>
          ) : (
            <button type="button" className="btn" onClick={() => setConfirming(true)}>
              삭제
            </button>
          )
        ) : null}
      </form>
      <p className="source-note" style={{ marginTop: 8 }}>
        저장하기 전에 그 키로 토큰을 받아 확인합니다. 시크릿은 암호화해서 DB에 두고 화면에는 다시 보이지 않습니다.
      </p>
      {save.error || remove.error ? (
        <p className="flag" role="alert">
          {save.error ?? remove.error}
        </p>
      ) : null}
    </Panel>
  );
}
