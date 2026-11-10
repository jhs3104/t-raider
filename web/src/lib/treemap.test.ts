import { describe, expect, it } from "vitest";
import { layoutSectors, squarify, type Rect } from "./treemap";

const BOUNDS: Rect = { x: 10, y: 20, w: 600, h: 400 };
const EPS = 1e-6;

const inside = (r: Rect, b: Rect) => r.x >= b.x - EPS && r.y >= b.y - EPS && r.x + r.w <= b.x + b.w + EPS && r.y + r.h <= b.y + b.h + EPS;

function overlap(a: Rect, b: Rect): number {
  const w = Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x);
  const h = Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y);
  return w > EPS && h > EPS ? w * h : 0;
}

describe("squarify", () => {
  const weights = [24, 9, 6, 5, 5, 3, 3, 2, 2, 1, 1, 0.5, 0.25];

  it("gives each cell an area proportional to its value and fills the rectangle", () => {
    const cells = squarify(weights, (w) => w, BOUNDS);
    const total = weights.reduce((a, b) => a + b, 0);
    expect(cells).toHaveLength(weights.length);
    for (const c of cells) {
      expect((c.w * c.h) / (BOUNDS.w * BOUNDS.h)).toBeCloseTo(c.item / total, 9);
    }
    expect(cells.reduce((s, c) => s + c.w * c.h, 0)).toBeCloseTo(BOUNDS.w * BOUNDS.h, 6);
  });

  it("keeps every cell inside the bounds and cells never overlap", () => {
    const cells = squarify(weights, (w) => w, BOUNDS);
    expect(cells.every((c) => inside(c, BOUNDS))).toBe(true);
    for (let i = 0; i < cells.length; i++) for (let j = i + 1; j < cells.length; j++) expect(overlap(cells[i]!, cells[j]!)).toBe(0);
  });

  it("puts the biggest value first and keeps cells reasonably square", () => {
    const cells = squarify(weights, (w) => w, BOUNDS);
    expect(cells[0]!.item).toBe(24);
    const ratios = cells.slice(0, 6).map((c) => Math.max(c.w / c.h, c.h / c.w));
    expect(Math.max(...ratios)).toBeLessThan(4);
  });

  it("drops non-positive values and handles empty or degenerate input", () => {
    expect(squarify([], (w: number) => w, BOUNDS)).toEqual([]);
    expect(squarify([0, -1, NaN], (w) => w, BOUNDS)).toEqual([]);
    expect(squarify([1, 2], (w) => w, { x: 0, y: 0, w: 0, h: 10 })).toEqual([]);
    const one = squarify([5], (w) => w, BOUNDS);
    expect(one).toEqual([{ item: 5, ...BOUNDS }]);
  });

  it("lays out hundreds of cells without leaving the bounds", () => {
    const many = Array.from({ length: 500 }, (_, i) => 1 / (i + 1));
    const cells = squarify(many, (w) => w, BOUNDS);
    expect(cells).toHaveLength(500);
    expect(cells.every((c) => inside(c, BOUNDS) && c.w > 0 && c.h > 0)).toBe(true);
    const total = many.reduce((a, b) => a + b, 0);
    expect(cells[250]!.w * cells[250]!.h).toBeCloseTo((many[250]! / total) * BOUNDS.w * BOUNDS.h, 6);
  });
});

describe("layoutSectors", () => {
  const sectors = [
    { name: "정보기술", items: [{ w: 8 }, { w: 6 }, { w: 3 }] },
    { name: "금융", items: [{ w: 4 }, { w: 2 }] },
    { name: "에너지", items: [{ w: 1 }] },
  ];

  it("sizes sectors by total weight and cells by weight inside the area below the header", () => {
    const placed = layoutSectors(sectors, (i) => i.w, 800, 500);
    const total = 24;
    for (const s of placed) {
      expect((s.w * s.h) / (800 * 500)).toBeCloseTo(s.weight / total, 9);
      const bodyArea = s.cells.reduce((sum, c) => sum + c.w * c.h, 0);
      expect(bodyArea).toBeCloseTo(s.w * (s.h - s.header), 6);
      for (const c of s.cells) {
        expect(inside(c, { x: s.x, y: s.y + s.header, w: s.w, h: s.h - s.header })).toBe(true);
        expect((c.w * c.h) / bodyArea).toBeCloseTo(c.item.w / s.weight, 9);
      }
    }
    expect(placed.map((s) => s.name)[0]).toBe("정보기술");
  });

  it("skips the header when the sector box is too small", () => {
    const placed = layoutSectors(sectors, (i) => i.w, 800, 500);
    const tiny = layoutSectors([{ name: "큰", items: [{ w: 1000 }] }, { name: "작은", items: [{ w: 1 }] }], (i) => i.w, 300, 200);
    expect(placed.every((s) => s.header === 18)).toBe(true);
    expect(tiny.find((s) => s.name === "작은")!.header).toBe(0);
  });
});
