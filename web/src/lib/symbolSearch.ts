import type { StockSearchItem } from "../api/types";
import { isKrCode } from "./labels";

/** 미국 티커 모양(영문 1~10자, 점·하이픈 허용). */
const US_TICKER = /^[A-Z][A-Z.-]{0,9}$/;

/**
 * 검색 창에서 Enter를 눌렀을 때 열 종목. 찾은 목록이 있으면 고른 줄(없으면 첫 줄),
 * 목록이 없으면 입력이 코드 모양일 때만 그대로 쓴다(서버가 꺼져 있어도 코드로는 열린다).
 */
export function pickSymbol(input: string, results: StockSearchItem[], active: number): string | null {
  const chosen = results[active] ?? results[0];
  if (chosen) return chosen.symbol;
  const code = input.trim().toUpperCase();
  if (isKrCode(code) || US_TICKER.test(code)) return code;
  return null;
}
