import Foundation

/// Reads one Notes folder through the Notes app's own scripting. It never changes a note.
final class AppleNotes {
    private var last: String?

    func folders() async throws -> [Choice] {
        struct Row: Decodable { var id: String; var name: String; var account: String }
        return try JSONDecoder().decode([Row].self, from: await run("folders", ""))
            .map { Choice(id: $0.id, name: $0.account.isEmpty ? $0.name : "\($0.name) (\($0.account))") }
            .sorted { $0.name < $1.name }
    }

    func sync(folder: String, with hub: HubClient) async throws {
        // A quick look first, so the notes are read only when one has changed.
        let stamp = String(decoding: try await run("stamp", folder), as: UTF8.self)
        if stamp == last { return }
        try await hub.notes(JSONDecoder().decode([NoteRow].self, from: await run("notes", folder)))
        last = stamp
    }

    func forget() { last = nil }

    private func run(_ what: String, _ folder: String) async throws -> Data {
        try await Task.detached(priority: .utility) {
            let p = Process(), out = Pipe(), err = Pipe()
            p.executableURL = URL(fileURLWithPath: "/usr/bin/osascript")
            p.arguments = ["-l", "JavaScript", "-e", Self.script, what, folder]
            p.standardOutput = out
            p.standardError = err
            try p.run()
            let data = out.fileHandleForReading.readDataToEndOfFile()
            let why = String(decoding: err.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
            p.waitUntilExit()
            if p.terminationStatus == 0 { return data }
            throw Problem(why.contains("-1743") ? "Allow Notes in System Settings, Privacy & Security, Automation." : "Notes could not be read. Check that the folder is still there.")
        }.value
    }

    /// Locked notes are left out. Pictures are taken out, because they can be many megabytes.
    static let script = #"""
    function run(argv) {
      const N = Application('Notes');
      if (argv[0] === 'folders') return JSON.stringify(N.folders().map(f => {
        let account = '';
        try { account = f.container().name() } catch (e) {}
        return { id: f.id(), name: f.name(), account };
      }));
      const notes = N.folders.byId(argv[1]).notes, ids = notes.id(), dates = notes.modificationDate();
      if (argv[0] === 'stamp') return argv[1] + '\n' + ids.map((id, i) => id + ' ' + dates[i].getTime()).join('\n');
      const names = notes.name(), locked = notes.passwordProtected();
      const order = ids.map((_, i) => i).filter(i => !locked[i]).sort((a, b) => dates[b] - dates[a]).slice(0, 300);
      const words = h => h.replace(/<[^>]*>/g, '').replace(/&nbsp;/g, ' ').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&amp;/g, '&').trim();
      return JSON.stringify(order.map(i => {
        // The first line of a note is its title, which is sent on its own.
        const b = notes.byId(ids[i]).body().replace(/<img\b[^>]*>/gi, '').replace(/^\s*<div>([\s\S]*?)<\/div>/, (all, first) => words(first) === names[i].trim() ? '' : all);
        return { id: ids[i], t: names[i], b: b.slice(0, 100000), at: dates[i].getTime() };
      }));
    }
    """#
}
