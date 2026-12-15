import { renderHook, act } from "@testing-library/react";
import { describe, it, expect } from "vitest";
import useSortableData from "../useSortableData";

describe("useSortableData hook", () => {
  // given
  const mockData = [
    { id: 1, info: { price: 50 }, name: "Zebra" },
    { id: 2, info: { price: 20 }, name: "Apple" },
    { id: 3, info: { price: 100 }, name: "Monkey" },
  ];

  it("should return unsorted data initially if no field is set", () => {
    // when
    const { result } = renderHook(() => useSortableData(mockData));

    // then
    expect(result.current.sortedData[0].name).toBe("Zebra");
  });

  it("should sort data alphabetically ascending", () => {
    // given
    const { result } = renderHook(() => useSortableData(mockData));

    // when
    act(() => {
      result.current.handleSort("name");
    });

    // then
    expect(result.current.sortedData[0].name).toBe("Apple");
    expect(result.current.sortedData[2].name).toBe("Zebra");
  });

  it.each([
    ["visitDate", "2026-03-08T02:30:00", "2026-03-08T03:00:00"],
    ["visitDate", "2026-03-29T02:30:00", "2026-03-29T03:00:00"],
    ["orderDate", "2026-03-29T01:00:00.12309", "2026-03-29T01:00:00.1231"],
    ["timestamp", "2026-10-25T02:50:00+02:00", "2026-10-25T02:10:00+01:00"],
  ])("orders %s chronologically starting at %s", (field, first, last) => {
    const rows = [{ [field]: last }, { [field]: first }];
    const { result } = renderHook(() => useSortableData(rows, { field, direction: "asc" }));
    expect(result.current.sortedData).toEqual([rows[1], rows[0]]);
    act(() => result.current.handleSort(field));
    expect(result.current.sortedData).toEqual(rows);
  });

  it("should sort nested numerical values", () => {
    // given
    const { result } = renderHook(() => useSortableData(mockData));

    // when
    act(() => {
      result.current.handleSort("info.price");
    });

    // then
    expect(result.current.sortedData[0].name).toBe("Apple"); // 20
    expect(result.current.sortedData[2].name).toBe("Monkey"); // 100
  });
});
