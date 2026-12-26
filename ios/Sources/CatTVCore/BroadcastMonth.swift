import Foundation

public enum BroadcastMonth {
    public static var calendar: Calendar {
        var value = Calendar(identifier: .gregorian)
        value.timeZone = .current
        return value
    }

    // A broadcast date has no time or UTC offset. Keep the local civil day.
    public static func day(_ text: String?) -> Date? {
        guard let text, text.utf8.count == 10 else { return nil }
        let parts = text.split(separator: "-", omittingEmptySubsequences: false)
        guard parts.map({ $0.count }) == [4, 2, 2],
              parts.allSatisfy({ $0.allSatisfy { $0.isASCII && $0.isNumber } }),
              let y = Int(parts[0]), y > 0, let m = Int(parts[1]), let d = Int(parts[2]) else { return nil }
        let c = calendar
        let input = DateComponents(year: y, month: m, day: d)
        guard let date = c.date(from: input), c.component(.year, from: date) == y,
              c.component(.month, from: date) == m, c.component(.day, from: date) == d else { return nil }
        return c.startOfDay(for: date)
    }

    public static func cells(containing date: Date) -> [Date?] {
        let c = calendar
        guard let first = c.dateInterval(of: .month, for: date)?.start,
              let days = c.range(of: .day, in: .month, for: date) else { return [] }
        let offset = (c.component(.weekday, from: first) + 5) % 7
        return Array<Date?>(repeating: nil, count: offset) + days.map {
            c.date(byAdding: .day, value: $0 - 1, to: first).map { c.startOfDay(for: $0) }
        }
    }

    public static func displayDays(containing date: Date) -> [Date] {
        let c = calendar
        guard let first = c.dateInterval(of: .month, for: date)?.start,
              let length = c.range(of: .day, in: .month, for: date)?.count else { return [] }
        let offset = (c.component(.weekday, from: first) + 5) % 7
        let total = ((offset + length + 6) / 7) * 7
        return (0..<total).compactMap {
            c.date(byAdding: .day, value: $0 - offset, to: first).map { c.startOfDay(for: $0) }
        }
    }

    public static func sameWeek(_ date: Date, as anchor: Date) -> Bool {
        var c = calendar
        c.firstWeekday = 2
        return c.isDate(date, equalTo: anchor, toGranularity: .weekOfYear)
    }
}
