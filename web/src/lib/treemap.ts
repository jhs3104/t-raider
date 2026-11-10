// 히트맵용 트리맵 배치. 화면 코드와 분리한 순수 함수라서 단위 테스트로 넓이 비례와 경계를 확인한다.
// Bruls, Huizing, van Wijk의 squarified 알고리즘: 칸의 가로세로 비가 1에 가까워지도록 줄을 쌓는다.

export interface Rect {
  x: number;
  y: number;
  w: number;
  h: number;
}

export interface Placed<T> extends Rect {
  item: T;
}

/** 줄 하나의 가장 나쁜 가로세로 비. side는 줄이 놓이는 짧은 변의 길이, area는 칸 넓이들. */
function worst(areas: number[], side: number): number {
  const sum = areas.reduce((a, b) => a + b, 0);
  const max = Math.max(...areas);
  const min = Math.min(...areas);
  return Math.max((side * side * max) / (sum * sum), (sum * sum) / (side * side * min));
}

/**
 * 값(value) 비례로 rect를 나눈다. 값이 0 이하인 항목은 뺀다. 결과 칸의 넓이 합은 rect 넓이와 같고, 칸은 서로 겹치지 않는다.
 * 입력 순서와 상관없이 큰 값부터 놓는다(같은 값이면 입력 순서 유지).
 */
export function squarify<T>(items: T[], value: (item: T) => number, rect: Rect): Placed<T>[] {
  const positive = items.map((item, i) => ({ item, v: value(item), i })).filter((e) => e.v > 0 && Number.isFinite(e.v));
  if (positive.length === 0 || rect.w <= 0 || rect.h <= 0) return [];
  positive.sort((a, b) => b.v - a.v || a.i - b.i);
  const total = positive.reduce((s, e) => s + e.v, 0);
  const scale = (rect.w * rect.h) / total;
  const nodes = positive.map((e) => ({ item: e.item, area: e.v * scale }));

  const out: Placed<T>[] = [];
  let { x, y, w, h } = rect;
  let row: typeof nodes = [];
  let index = 0;

  const flush = () => {
    const sum = row.reduce((s, n) => s + n.area, 0);
    if (w >= h) {
      // 짧은 변은 높이: 왼쪽에 세로 줄을 놓는다.
      const rowW = sum / h;
      let cy = y;
      for (const n of row) {
        const ch = n.area / rowW;
        out.push({ item: n.item, x, y: cy, w: rowW, h: ch });
        cy += ch;
      }
      x += rowW;
      w -= rowW;
    } else {
      const rowH = sum / w;
      let cx = x;
      for (const n of row) {
        const cw = n.area / rowH;
        out.push({ item: n.item, x: cx, y, w: cw, h: rowH });
        cx += cw;
      }
      y += rowH;
      h -= rowH;
    }
    row = [];
  };

  while (index < nodes.length) {
    const node = nodes[index]!;
    const side = Math.min(w, h);
    const areas = row.map((n) => n.area);
    if (row.length === 0 || worst([...areas, node.area], side) <= worst(areas, side)) {
      row.push(node);
      index += 1;
    } else {
      flush();
    }
  }
  if (row.length > 0) {
    // 마지막 줄은 남은 공간을 정확히 채운다.
    flush();
  }
  return out;
}

export interface SectorInput<T> {
  name: string;
  items: T[];
}

export interface PlacedSector<T> extends Rect {
  name: string;
  weight: number;
  /** 업종 머리띠가 차지하는 높이. 0이면 머리띠를 그리지 않는다. */
  header: number;
  cells: Placed<T>[];
}

/**
 * 업종 → 종목 두 단계 배치. 업종 칸은 비중 합 비례로 나누고, 그 안 위쪽 headerHeight를 머리띠로 떼어 종목을 나눈다.
 * 업종 칸이 머리띠를 둘 만큼 크지 않으면(높이 < minHeaderRoom) 머리띠 없이 종목만 놓는다.
 */
export function layoutSectors<T>(
  sectors: SectorInput<T>[],
  weight: (item: T) => number,
  width: number,
  height: number,
  headerHeight = 18,
  minHeaderRoom = 40,
): PlacedSector<T>[] {
  const withWeight = sectors.map((s) => ({ ...s, weight: s.items.reduce((sum, it) => sum + Math.max(weight(it), 0), 0) }));
  const placed = squarify(withWeight, (s) => s.weight, { x: 0, y: 0, w: width, h: height });
  return placed.map((p) => {
    const header = p.h >= minHeaderRoom && p.w >= minHeaderRoom ? headerHeight : 0;
    const body: Rect = { x: p.x, y: p.y + header, w: p.w, h: p.h - header };
    return {
      name: p.item.name,
      weight: p.item.weight,
      x: p.x,
      y: p.y,
      w: p.w,
      h: p.h,
      header,
      cells: squarify(p.item.items, weight, body),
    };
  });
}
