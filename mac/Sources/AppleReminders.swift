import EventKit
import Foundation

struct Choice: Identifiable, Hashable {
    var id: String
    var name: String
}

/// Reads and changes one Reminders list.
@MainActor
final class AppleReminders {
    private let store = EKEventStore()
    private let madeKey = "madeReminders"

    /// Reminders this Mac made for the hub, by Apple id, until the hub has seen them.
    private var made: [String: String] {
        get { UserDefaults.standard.dictionary(forKey: madeKey) as? [String: String] ?? [:] }
        set { UserDefaults.standard.set(newValue, forKey: madeKey) }
    }

    func allow() async throws {
        guard try await store.requestFullAccessToReminders() else {
            throw Problem("Allow Reminders in System Settings, Privacy & Security.")
        }
    }

    func lists() -> [Choice] {
        store.calendars(for: .reminder).filter(\.allowsContentModifications)
            .map { Choice(id: $0.calendarIdentifier, name: "\($0.title) (\($0.source.title))") }
            .sorted { $0.name < $1.name }
    }

    func sync(list id: String, with hub: HubClient) async throws {
        guard EKEventStore.authorizationStatus(for: .reminder) == .fullAccess else { throw Problem("Allow Reminders in System Settings, Privacy & Security.") }
        guard let list = store.calendar(withIdentifier: id) else { throw Problem("That list is no longer in Reminders.") }
        // Ticked-off reminders leave the tablet after a week.
        let weekAgo = Calendar.current.date(byAdding: .day, value: -7, to: .now)
        let open = try await fetch(store.predicateForIncompleteReminders(withDueDateStarting: nil, ending: nil, calendars: [list]))
        let done = try await fetch(store.predicateForCompletedReminders(withCompletionDateStarting: weekAgo, ending: nil, calendars: [list]))

        let sent = made
        let rows = (open + done).map { ReminderRow(ext: $0.calendarItemIdentifier, t: $0.title ?? "", due: day($0.dueDateComponents), done: $0.isCompleted, app: sent[$0.calendarItemIdentifier]) }
        let changes = try await hub.reminders(list: list.title, rows)
        // The hub has seen these now.
        made = made.filter { sent[$0.key] == nil }

        var refused = 0
        for c in changes {
            // Asked for again each time, because a reset after a refusal makes the old one unusable.
            guard let list = store.calendar(withIdentifier: id) else { break }
            do { try make(c, in: list) } catch { store.reset(); refused += 1 }
        }
        if refused > 0 { throw Problem("Reminders did not accept \(refused) of the changes.") }
    }

    private func make(_ c: ReminderChange, in list: EKCalendar) throws {
        if c.op == "create" {
            let r = EKReminder(eventStore: store)
            r.calendar = list
            fill(r, c.set)
            try store.save(r, commit: true)
            made[r.calendarItemIdentifier] = c.app
            return
        }
        // It may have been moved or deleted in the meantime. Only ever touch the chosen list.
        guard let ext = c.ext, let r = store.calendarItem(withIdentifier: ext) as? EKReminder, r.calendar.calendarIdentifier == list.calendarIdentifier else { return }
        if c.op == "delete" { try store.remove(r, commit: true) } else if c.op == "update" { fill(r, c.set); try store.save(r, commit: true) }
    }

    private func fill(_ r: EKReminder, _ f: ReminderChange.Fields) {
        if let t = f.t { r.title = t }
        if f.setsDue {
            let old = r.dueDateComponents
            var new = f.due.flatMap(components)
            // The tablet shows only the day, so keep the time that was set in Apple's app.
            if new != nil, let h = old?.hour { new?.hour = h; new?.minute = old?.minute ?? 0; new?.timeZone = old?.timeZone }
            r.dueDateComponents = new
            let before = old.flatMap(Calendar.current.date(from:))
            let after = new.flatMap(Calendar.current.date(from:))
            for a in r.alarms ?? [] where a.absoluteDate != nil && a.absoluteDate == before {
                r.removeAlarm(a)
                if let after, new?.hour != nil { r.addAlarm(EKAlarm(absoluteDate: after)) }
            }
        }
        if let d = f.done { r.isCompleted = d == 1 }
    }

    private func fetch(_ p: NSPredicate) async throws -> [EKReminder] {
        // Nothing at all means the read failed. An empty list must not be sent then, because the tablet would clear its own.
        let found: [EKReminder]? = await withCheckedContinuation { c in store.fetchReminders(matching: p) { c.resume(returning: $0) } }
        guard let found else { throw Problem("Reminders could not be read.") }
        return found
    }

    private func day(_ c: DateComponents?) -> String? {
        guard let y = c?.year, let m = c?.month, let d = c?.day else { return nil }
        return String(format: "%04d-%02d-%02d", y, m, d)
    }

    private func components(_ s: String) -> DateComponents? {
        let p = s.split(separator: "-").compactMap { Int($0) }
        guard p.count == 3 else { return nil }
        return DateComponents(calendar: Calendar(identifier: .gregorian), year: p[0], month: p[1], day: p[2])
    }
}
