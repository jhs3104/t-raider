/** 장 상태 칩: 열려 있으면 연두, 아니면 회색. */
export function StatusChip({ status, label }: { status: string | null | undefined; label: string }) {
  return <span className={`status-chip${status === "OPEN" ? " status-chip--open" : ""}`}>{label}</span>;
}
