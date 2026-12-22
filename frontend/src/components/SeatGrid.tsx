import { memo, useMemo } from "react";
import type { Seat } from "../types";

interface SeatGridProps {
  section: string;
  seats: Seat[];
  selectedSeatId: number | null;
  onSelectSeat: (seat: Seat) => void;
  onClose: () => void;
}

// 부모가 입력창 한 글자마다 다시 그려져도 좌석이 같으면 이 격자는 다시 그리지 않는다(onSelectSeat/onClose는 안정된 함수여야 한다).
export const SeatGrid = memo(function SeatGrid({ section, seats, selectedSeatId, onSelectSeat, onClose }: SeatGridProps) {
  // 열마다 전체 좌석을 거르지 않고 한 번에 묶는다.
  const rows = useMemo(() => {
    const byRow = new Map<number, Seat[]>();
    for (const seat of seats) {
      const row = byRow.get(seat.rowNo);
      if (row) row.push(seat);
      else byRow.set(seat.rowNo, [seat]);
    }
    return [...byRow.entries()]
      .sort(([a], [b]) => a - b)
      .map(([rowNo, rowSeats]) => ({ rowNo, rowSeats: rowSeats.sort((a, b) => a.seatNumber - b.seatNumber) }));
  }, [seats]);
  const grade = seats[0]?.grade ?? "";

  return (
    <div className="seat-grid-panel">
      <div className="seat-grid-header">
        <h3>{section}</h3>
        <button type="button" className="btn-secondary" onClick={onClose}>
          지도로 돌아가기
        </button>
      </div>
      <div className="seat-grid-scroll">
        {rows.map(({ rowNo, rowSeats }) => {
          return (
            <div key={rowNo} className="seat-grid-row">
              <span className="seat-grid-row-label">{rowNo}열</span>
              {rowSeats.map((seat) => {
                const isSelected = seat.id === selectedSeatId;
                const isAvailable = seat.status === "AVAILABLE";
                const className = [
                  "seat-dot",
                  isSelected ? "seat-dot-selected" : isAvailable ? `seat-dot-available grade-${seat.grade}` : "seat-dot-unavailable",
                ].join(" ");
                return (
                  <button
                    key={seat.id}
                    type="button"
                    className={className}
                    disabled={!isAvailable && !isSelected}
                    title={`${seat.section} ${seat.seatNo}`}
                    aria-label={`${seat.section} ${seat.seatNo} ${isSelected ? "선택됨" : isAvailable ? "선택 가능" : "선택 불가"}`}
                    aria-pressed={isSelected}
                    onClick={() => onSelectSeat(seat)}
                  >
                    {seat.seatNumber}
                  </button>
                );
              })}
            </div>
          );
        })}
      </div>
      <div className="seat-legend">
        <span>
          <span className={`seat-legend-swatch grade-swatch-${grade}`} />
          선택 가능
        </span>
        <span>
          <span className="seat-legend-swatch swatch-selected" />
          선택됨
        </span>
        <span>
          <span className="seat-legend-swatch swatch-unavailable" />
          선택 불가
        </span>
      </div>
    </div>
  );
});
