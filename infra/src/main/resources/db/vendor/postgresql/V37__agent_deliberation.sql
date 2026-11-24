-- 에이전트 협의 (ADR-0022 3절). 매매 의견을 초안 → 검토 → (되묻기) → 최종으로 만들고 단계마다 메시지 하나를 남긴다.
-- 표는 그대로 넣기만 한다(V34의 트리거가 UPDATE·DELETE·TRUNCATE를 계속 막는다). 열을 더하는 것은 행을 고치지 않는다.
-- 옛 메시지(공시 판정, 분위기, 한 번짜리 의견 opinion-v1·v2)는 step·deliberation_id가 null이고 copied_from_draft가 false다.
alter table agent_message add column deliberation_id uuid;
alter table agent_message add column step varchar(10);
alter table agent_message add column copied_from_draft boolean not null default false;

-- 검토 에이전트 OPINION_REVIEW를 더한다.
alter table agent_message drop constraint agent_message_agent_check;
alter table agent_message add constraint agent_message_agent_check
    check (agent in ('DISCLOSURE', 'MARKET_MOOD', 'TRADE_OPINION', 'OPINION_REVIEW'));

alter table agent_message drop constraint agent_message_required_by_agent;
alter table agent_message add constraint agent_message_required_by_agent check (
    (agent = 'DISCLOSURE' and subject_article_id is not null and symbol <> ''
        and label in ('positive', 'negative', 'neutral'))
    or (agent = 'MARKET_MOOD' and session_date is not null and rule_version is not null and symbol = ''
        and label in ('risk_on', 'neutral', 'risk_off', 'unknown'))
    or (agent = 'TRADE_OPINION' and trigger_cluster_id is not null and symbol <> ''
        and label in ('buy', 'sell', 'hold'))
    or (agent = 'OPINION_REVIEW' and trigger_cluster_id is not null and symbol <> '' and step = 'REVIEW'
        and label in ('none', 'challenge'))
);

-- 단계: 초안·최종은 의견, 검토는 검토 에이전트. 단계가 있으면 협의 ID가 있다. 초안을 그대로 옮긴 표시는 최종만 갖는다.
alter table agent_message add constraint agent_message_step check (
    (step is null and deliberation_id is null and copied_from_draft = false)
    or (agent = 'TRADE_OPINION' and step = 'DRAFT' and deliberation_id is not null and copied_from_draft = false)
    or (agent = 'TRADE_OPINION' and step = 'FINAL' and deliberation_id is not null)
    or (agent = 'OPINION_REVIEW' and step = 'REVIEW' and deliberation_id is not null and copied_from_draft = false)
);

-- 의견의 트리거 유일성은 최종(과 단계가 없는 옛 의견)에만 건다. 프롬프트 버전마다라서 1단계(그림자)에는 같은 묶음에
-- 한 번짜리 의견(opinion-v2)과 협의의 최종(opinion-v3)이 함께 있을 수 있다. 실패한 협의를 다시 하면 초안이 여러 개일 수 있다.
drop index ux_agent_message_opinion_trigger;
create unique index ux_agent_message_opinion_trigger on agent_message (trigger_cluster_id, prompt_version)
    where agent = 'TRADE_OPINION' and (step is null or step = 'FINAL');
-- 협의 안의 각 단계는 하나다.
create unique index ux_agent_message_deliberation_step on agent_message (deliberation_id, step)
    where deliberation_id is not null;

-- 입력 링크 REPLY_TO: 이 단계가 답한 이전 단계 메시지.
alter table agent_message_input drop constraint agent_message_input_input_kind_check;
alter table agent_message_input add constraint agent_message_input_input_kind_check
    check (input_kind in ('ARTICLE', 'JUDGMENT', 'CLUSTER', 'TRIGGER_CLUSTER', 'MESSAGE', 'INDICATOR', 'REPLY_TO'));

alter table agent_rejection drop constraint agent_rejection_agent_check;
alter table agent_rejection add constraint agent_rejection_agent_check
    check (agent in ('DISCLOSURE', 'MARKET_MOOD', 'TRADE_OPINION', 'OPINION_REVIEW'));

-- 초안도 같은 방법으로 채점한다(variant = draft, ADR-0022 4절). 최종은 지금처럼 main이다.
alter table agent_outcome drop constraint agent_outcome_variant_check;
alter table agent_outcome add constraint agent_outcome_variant_check
    check (variant in ('main', 'combined', 'numeric', 'llm', 'draft'));

-- 엔진은 최종만 읽는다: 단계가 FINAL이거나 단계가 없는 옛 의견. 초안과 검토는 엔진에 보이지 않는다.
-- 열은 V36과 같다(엔진 코드는 바뀌지 않는다). 규칙 파일이 opinion-v2를 고정하므로 1단계에서 엔진이 쓰는 의견은 그대로다.
create or replace view trading_opinion_v as
select m.id as message_id, m.symbol, m.market, m.model_id, m.prompt_version,
       m.label as action, m.probability, m.threshold, m.withheld, m.late,
       m.created_at as decided_at, m.trigger_cluster_id
from agent_message m
where m.agent = 'TRADE_OPINION' and (m.step is null or m.step = 'FINAL');
