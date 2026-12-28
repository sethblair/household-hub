import EventKit
import Foundation
import SwiftUI

enum Part: String, CaseIterable, Identifiable {
    case reminders, notes, photos
    var id: String { rawValue }
    var title: String { ["reminders": "Reminders list", "notes": "Notes folder", "photos": "Photo album"][rawValue]! }
    var detail: String {
        switch self {
        case .reminders: return "Changes go both ways."
        case .notes: return "Shown on the tablet. If you allow it, notes written on the tablet are added to this folder, and anyone you share the folder with will see them. The Notes app opens in the background."
        case .photos: return "The newest 500 pictures, made smaller, without their location."
        }
    }
    /// Reminders and notes often, because people wait for them. Notes only asks the tablet, and reads the folder when needed.
    var every: TimeInterval { self == .photos ? 600 : 20 }
}

@MainActor
final class Model: ObservableObject {
    @Published var address = UserDefaults.standard.string(forKey: "address") ?? ""
    @Published var paired = false
    @Published var message = ""
    @Published var choices: [Part: [Choice]] = [:]
    @Published var chosen: [Part: String] = [:]
    @Published var status: [Part: String] = [:]
    /// Whether someone agreed that notes from the tablet go into the chosen folder.
    @Published private(set) var writesNotes = UserDefaults.standard.bool(forKey: "writesNotes")

    private var hub: HubClient?
    private let reminders = AppleReminders(), notes = AppleNotes(), photos = ApplePhotos()
    private var due: [Part: Date] = [:]
    private var busy: Set<Part> = []
    private var timer: Timer?
    private var awake: NSObjectProtocol?

    init() {
        for p in Part.allCases { chosen[p] = UserDefaults.standard.string(forKey: "chosen." + p.rawValue) }
        if let url = HubClient.address(address), let key = KeyStore.load() { hub = HubClient(base: url, token: key); paired = true }
        // Without this, macOS slows the app down while its window is hidden. The Mac can still sleep.
        awake = ProcessInfo.processInfo.beginActivity(options: .userInitiatedAllowingIdleSystemSleep, reason: "Keeping the household tablet up to date")
        NotificationCenter.default.addObserver(forName: .EKEventStoreChanged, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.due[.reminders] = .now.addingTimeInterval(1) }
        }
        timer = Timer.scheduledTimer(withTimeInterval: 2, repeats: true) { [weak self] _ in Task { @MainActor in self?.tick() } }
    }

    func pair(_ code: String) async {
        guard let url = HubClient.address(address) else { message = "Type the address the tablet shows. It starts with 100."; return }
        do {
            let key = try await HubClient.pair(url, code: code, name: Host.current().localizedName ?? "Mac")
            try KeyStore.save(key)
            UserDefaults.standard.set(address, forKey: "address")
            hub = HubClient(base: url, token: key)
            paired = true
            message = ""
        } catch { message = error.localizedDescription }
    }

    func unpair() {
        KeyStore.delete()
        for p in Part.allCases { set(p, nil) }
        hub = nil
        paired = false
        writeNotes(false)
        message = "To take its reminders, notes and photos off the tablet too, remove this Mac there."
    }

    /// Asks macOS for permission the first time, then lists what there is to choose from.
    func look(_ p: Part) async {
        do {
            switch p {
            case .reminders: try await reminders.allow(); choices[p] = reminders.lists()
            case .notes: choices[p] = try await notes.folders()
            case .photos: try await photos.allow(); choices[p] = photos.albums()
            }
            status[p] = nil
        } catch { status[p] = error.localizedDescription }
    }

    func choose(_ p: Part, _ id: String?) {
        guard id != chosen[p] else { return }
        set(p, id)
        // Another folder can be shared with other people, so it needs its own yes.
        if p == .notes { writeNotes(false) }
        due[p] = .now
        if id != nil { status[p] = "Sending…"; return }
        status[p] = nil
        guard let hub else { return }
        Task {
            do {
                switch p {
                case .reminders: _ = try await hub.reminders(list: "", [])
                case .notes: _ = try await hub.notes(folder: "", write: false, [])
                case .photos: _ = try await hub.photos([])
                }
            } catch { status[p] = error.localizedDescription }
        }
    }

    func writeNotes(_ on: Bool) {
        writesNotes = on
        UserDefaults.standard.set(on, forKey: "writesNotes")
        notes.forget()
        due[.notes] = .now
    }

    private func set(_ p: Part, _ id: String?) {
        chosen[p] = id
        UserDefaults.standard.set(id, forKey: "chosen." + p.rawValue)
    }

    private func tick() {
        guard let hub else { return }
        for p in Part.allCases {
            guard let id = chosen[p], !busy.contains(p), (due[p] ?? .distantPast) <= .now else { continue }
            busy.insert(p)
            due[p] = .now.addingTimeInterval(p.every)
            Task {
                do {
                    switch p {
                    case .reminders: try await reminders.sync(list: id, with: hub)
                    case .notes: try await notes.sync(folder: id, write: writesNotes, with: hub)
                    case .photos: try await photos.sync(album: id, with: hub)
                    }
                    if chosen[p] == id { status[p] = "Up to date at \(Date.now.formatted(date: .omitted, time: .shortened))" }
                } catch {
                    if chosen[p] == id { status[p] = error.localizedDescription }
                    due[p] = .now.addingTimeInterval(p == .reminders ? 20 : 60)
                }
                busy.remove(p)
            }
        }
    }
}
