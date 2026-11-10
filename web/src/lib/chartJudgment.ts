import type { ChartDirection } from "../api/types";
import type { Tone } from "./format";

/** 상승=up(빨강), 하락=down(파랑), 중립·판단 보류=neutral. */
export function directionTone(direction: ChartDirection, withheld: boolean): Tone {
  if (withheld) return "neutral";
  if (direction === "UP") return "up";
  if (direction === "DOWN") return "down";
  return "neutral";
}

const LABEL: Record<ChartDirection, string> = { UP: "상승", DOWN: "하락", NEUTRAL: "중립" };

/** 배지 글자. 판단 보류면 방향 대신 "판단 보류"를 쓴다. 색만으로 구분하지 않게 글자를 늘 함께 쓴다. */
export function directionText(direction: ChartDirection, withheld: boolean): string {
  return withheld ? "판단 보류" : LABEL[direction];
}

/** 요청 단추를 막는 이유. 막을 이유가 없으면 null. */
export function requestBlockedReason(enabled: boolean, sample: boolean, hasCandles: boolean): string | null {
  if (sample) return "서버에 연결되면 차트 해석을 요청할 수 있습니다";
  if (!enabled) return "차트 판정 모델이 설정되지 않았습니다. OLLAMA_BASE_URL과 OLLAMA_MODEL을 넣고 앱을 다시 시작하세요";
  if (!hasCandles) return "일봉이 있어야 해석할 수 있습니다";
  return null;
}

/** 요청 결과 안내. 이미 판정한 봉이면 새로 만들지 않았다고 알린다. */
export function createdNotice(created: boolean, asOfBar: string): string {
  return created ? `${asOfBar} 봉 기준으로 판정했습니다` : `${asOfBar} 봉은 이미 판정했습니다. 새 일봉이 생기면 다시 요청할 수 있습니다`;
}
