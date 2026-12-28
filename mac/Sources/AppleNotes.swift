import Foundation

/// Keeps one Notes folder and the tablet in step through the Notes app's own scripting.
/// It only reads until someone allows more. Then it adds notes, and changes plain ones. It never deletes a note.
final class AppleNotes {
    private struct Row: Decodable {
        var id: String
        var t: String
        var b: String
        var at: Int64
        var plain: Bool
        /// The text was too long to send whole.
        var cut: Bool
    }
    private struct Wrote: Decodable { var id: String; var at: Int64 }
    private struct Job: Encodable { var ext: String?; var t: String; var b: String; var at: Int64; var trust: Bool }

    private var last: String?
    private var read = Date.distantPast
    private let madeKey = "madeNotes", wroteKey = "wroteNotes"

    /// Notes this Mac made for the hub, by Apple id, until the hub has seen them.
    private var made: [String: String] {
        get { UserDefaults.standard.dictionary(forKey: madeKey) as? [String: String] ?? [:] }
        set { UserDefaults.standard.set(newValue, forKey: madeKey) }
    }

    /// When this Mac last wrote each note. While that is still its time, nobody has added anything scripting could lose.
    private var wrote: [String: Int64] {
        get { (UserDefaults.standard.dictionary(forKey: wroteKey) as? [String: NSNumber] ?? [:]).mapValues(\.int64Value) }
        set { UserDefaults.standard.set(newValue.mapValues { NSNumber(value: $0) }, forKey: wroteKey) }
    }

    func folders() async throws -> [Choice] {
        struct Folder: Decodable { var id: String; var name: String; var account: String }
        return try JSONDecoder().decode([Folder].self, from: await run("folders", ""))
            .map { Choice(id: $0.id, name: $0.account.isEmpty ? $0.name : "\($0.name) (\($0.account))") }
            .sorted { $0.name < $1.name }
    }

    /// Asks the hub often whether something is waiting. Reads Notes itself only then, and every ten minutes.
    func sync(folder: String, write: Bool, with hub: HubClient) async throws {
        let waiting = try await hub.notesWaiting()
        guard waiting || Date.now.timeIntervalSince(read) >= 600 else { return }
        read = .now
        do { try await send(folder, write, hub, waiting) } catch { forget(); throw error }
    }

    func forget() {
        last = nil
        read = .distantPast
    }

    private func send(_ folder: String, _ write: Bool, _ hub: HubClient, _ waiting: Bool) async throws {
        // A quick look first, so the notes are read only when one has changed.
        let stamp = String(decoding: try await run("stamp", folder), as: UTF8.self)
        if stamp == last, !waiting { return }
        last = nil
        // The second time tells the hub what the first one wrote.
        for _ in 1...2 {
            let rows = try JSONDecoder().decode([Row].self, from: await run("notes", folder))
            let known = made, times = wrote
            let changes = try await hub.notes(folder: folder, write: write, rows.map {
                NoteRow(id: $0.id, t: $0.t, b: $0.b, at: $0.at, plain: !$0.cut && ($0.plain || times[$0.id] == $0.at), app: known[$0.id])
            })
            // The hub has seen these now.
            let seen = Set(rows.map(\.id))
            made = made.filter { !seen.contains($0.key) }
            wrote = wrote.filter { seen.contains($0.key) }
            if changes.isEmpty || !write { last = stamp; return }

            var refused = 0
            for c in changes {
                // Made already, but Notes did not list it yet.
                if c.op == "create", made.values.contains(c.app) { continue }
                let job = Job(ext: c.ext, t: c.t, b: c.b, at: c.at, trust: c.ext.map { wrote[$0] == c.at } ?? false)
                guard let done = try JSONDecoder().decode(Wrote?.self, from: await run("write", folder, JSONEncoder().encode(job))) else { refused += 1; continue }
                if c.op == "create" { made[done.id] = c.app }
                wrote[done.id] = done.at
            }
            if refused > 0 { throw Problem("\(refused) of the changes did not fit what is in Notes now. This Mac will try again.") }
        }
    }

    private func run(_ what: String, _ folder: String, _ input: Data = Data()) async throws -> Data {
        try await Task.detached(priority: .utility) {
            let p = Process(), into = Pipe(), out = Pipe(), err = Pipe()
            p.executableURL = URL(fileURLWithPath: "/usr/bin/osascript")
            p.arguments = ["-l", "JavaScript", "-e", Self.script, what, folder]
            p.standardInput = into
            p.standardOutput = out
            p.standardError = err
            // If the script stops early, writing to it must fail and not end this app.
            _ = fcntl(into.fileHandleForWriting.fileDescriptor, F_SETNOSIGPIPE, 1)
            try p.run()
            // The words of a note go in this way, because other programs can see a command's arguments.
            try? into.fileHandleForWriting.write(contentsOf: input)
            try? into.fileHandleForWriting.close()
            let data = out.fileHandleForReading.readDataToEndOfFile()
            let why = String(decoding: err.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self)
            p.waitUntilExit()
            if p.terminationStatus == 0 { return data }
            throw Problem(why.contains("-1743") ? "Allow Notes in System Settings, Privacy & Security, Automation." : "Notes could not be read or changed. Check that the folder is still there.")
        }.value
    }

    /// Locked notes are left out. Pictures are taken out, because they can be many megabytes.
    /// A note is plain when it has nothing but words, headings, bold, italic and underline. A checklist looks like any
    /// other list to a script, so a note with a list is not plain.
    static let script = #"""
    function run(argv) {
      const N = Application('Notes'), what = argv[0];
      if (what === 'folders') return JSON.stringify(N.folders().map(f => {
        let account = '';
        try { account = f.container().name() } catch (e) {}
        return { id: f.id(), name: f.name(), account };
      }));
      const folder = N.folders.byId(argv[1]), notes = folder.notes, TITLE = /^\s*<div>([\s\S]*?)<\/div>/;
      const words = h => h.replace(/<[^>]*>/g, '').replace(/&nbsp;/g, ' ').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#39;/g, "'").replace(/&amp;/g, '&').trim();
      const tight = s => s.replace(/\s+/g, '');
      // The first line of a note is its title, which is sent on its own.
      const parts = (body, name) => { const m = TITLE.exec(body); return m && words(m[1]) === name.trim() ? [m[0], body.slice(m[0].length)] : ['', body] };
      const plain = (note, body, name) => {
        try {
          const [title, rest] = parts(body, name);
          return rest.length <= 100000 && !/<(?!\/?(div|br|h1|h2|h3|b|i|u)>)/i.test(rest) && !/<(?!\/?(div|br|h1|h2|h3|b|i|u|span)\b)/i.test(title)
            && note.attachments.length === 0 && tight(words(body)) === tight(note.plaintext());
        } catch (e) { return false }
      };
      if (what === 'write') {
        ObjC.import('Foundation');
        const c = JSON.parse($.NSString.alloc.initWithDataEncoding($.NSFileHandle.fileHandleWithStandardInput.readDataToEndOfFile, 4).js);
        const safe = c.t.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
        let title = c.t.trim() ? '<div><h1>' + safe + '</h1></div>' : '', note;
        if (c.ext == null) {
          note = N.Note({ body: title + c.b });
          notes.push(note);
        } else {
          // Only while it is still the note the tablet saw, in this folder.
          if (!notes.id().includes(c.ext)) return 'null';
          note = notes.byId(c.ext);
          if (note.passwordProtected() || note.modificationDate().getTime() !== c.at) return 'null';
          const body = note.body(), name = note.name();
          if (!c.trust && !plain(note, body, name)) return 'null';
          // An unchanged title keeps its looks.
          const old = parts(body, name)[0];
          if (old && words(old) === c.t.trim()) title = old;
          note.body = title + c.b;
        }
        return JSON.stringify({ id: note.id(), at: note.modificationDate().getTime() });
      }
      const ids = notes.id(), dates = notes.modificationDate();
      if (what === 'stamp') return argv[1] + '\n' + ids.map((id, i) => id + ' ' + dates[i].getTime()).join('\n');
      const names = notes.name(), locked = notes.passwordProtected();
      const order = ids.map((_, i) => i).filter(i => !locked[i]).sort((a, b) => dates[b] - dates[a]).slice(0, 300);
      return JSON.stringify(order.map(i => {
        const note = notes.byId(ids[i]), body = note.body();
        const b = parts(body.replace(/<img\b[^>]*>/gi, ''), names[i])[1];
        return { id: ids[i], t: names[i], b: b.slice(0, 100000), at: dates[i].getTime(), cut: b.length > 100000, plain: plain(note, body, names[i]) };
      }));
    }
    """#
}
