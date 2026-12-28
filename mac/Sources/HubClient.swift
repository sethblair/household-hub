import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

struct Problem: LocalizedError {
    let errorDescription: String?
    init(_ text: String) { errorDescription = text }
}

struct ReminderRow: Encodable, Equatable {
    var ext: String
    var t: String
    var due: String?
    var done: Bool
    /// The hub's own id, when this Mac made the reminder for one of the hub's items.
    var app: String?
}

struct ReminderChange: Decodable {
    struct Fields: Decodable {
        var t: String?
        var due: String?
        var done: Int?
        /// `due` can be there and empty, which means "remove the date".
        var setsDue: Bool

        enum Key: String, CodingKey { case t, due, done }
        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: Key.self)
            t = try c.decodeIfPresent(String.self, forKey: .t)
            due = try c.decodeIfPresent(String.self, forKey: .due)
            done = try c.decodeIfPresent(Int.self, forKey: .done)
            setsDue = c.contains(.due)
        }
    }
    var op: String
    var app: String
    var ext: String?
    var set: Fields
}

struct NoteRow: Encodable {
    var id: String
    var t: String
    var b: String
    var at: Int64
    /// Writing the note back loses nothing.
    var plain: Bool
    /// The hub's own id, when this Mac made the note for one of the hub's.
    var app: String?
}

struct NoteChange: Decodable {
    var op: String
    var app: String
    var ext: String?
    var t: String
    var b: String
    /// The time Apple's copy must still have.
    var at: Int64
}

struct PhotoRow: Encodable {
    var id: String
    var w: Int
    var h: Int
    var at: Int64
}

/// Talks to the household hub, and to nothing else.
final class HubClient: NSObject, URLSessionTaskDelegate {
    let base: URL
    let token: String?
    private lazy var session: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.httpShouldSetCookies = false
        c.httpCookieAcceptPolicy = .never
        c.timeoutIntervalForRequest = 30
        return URLSession(configuration: c, delegate: self, delegateQueue: nil)
    }()

    init(base: URL, token: String?) {
        self.base = base
        self.token = token
    }

    /// Accepts only an address on the household's private Tailscale network, or this Mac itself.
    static func address(_ typed: String) -> URL? {
        var text = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        if !text.contains("://") { text = "http://" + text }
        guard let c = URLComponents(string: text), c.scheme == "http", let host = c.host, c.user == nil, isPrivate(host) else { return nil }
        return URL(string: "http://\(host):\(c.port ?? 8420)")
    }

    static func isPrivate(_ host: String) -> Bool {
        let p = host.split(separator: ".", omittingEmptySubsequences: false).map { part in part.allSatisfy(\.isNumber) ? UInt8(part) : nil }
        guard p.count == 4, let a = p[0], let b = p[1], p[2] != nil, p[3] != nil else { return false }
        return (a == 100 && (64...127).contains(b)) || a == 127
    }

    /// The tunnel is what encrypts the traffic, so nothing is sent while Tailscale is off.
    static func tailscaleIsOn() -> Bool {
        var first: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&first) == 0 else { return false }
        defer { freeifaddrs(first) }
        var next = first
        while let i = next {
            next = i.pointee.ifa_next
            guard let a = i.pointee.ifa_addr, a.pointee.sa_family == sa_family_t(AF_INET) else { continue }
            let ip = a.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { UInt32(bigEndian: $0.pointee.sin_addr.s_addr) }
            if ip >> 24 == 100, (64...127).contains((ip >> 16) & 0xff) { return true }
        }
        return false
    }

    static func pair(_ base: URL, code: String, name: String) async throws -> String {
        struct Answer: Decodable { var token: String }
        let data = try await HubClient(base: base, token: nil).post("api/pair", ["code": code, "name": name, "kind": "mac"])
        return try JSONDecoder().decode(Answer.self, from: data).token
    }

    /// Sends the whole list and returns what to change in Apple's.
    func reminders(list: String, _ items: [ReminderRow]) async throws -> [ReminderChange] {
        struct Body: Encodable { var list: String; var items: [ReminderRow] }
        struct Answer: Decodable { var changes: [ReminderChange] }
        return try JSONDecoder().decode(Answer.self, from: await post("api/mac/reminders", Body(list: list, items: items))).changes
    }

    /// Whether a screen has something for the Notes folder.
    func notesWaiting() async throws -> Bool {
        struct Answer: Decodable { var notes: Bool? }
        return try JSONDecoder().decode(Answer.self, from: await send("GET", "api/mac/status", nil, "application/json")).notes ?? false
    }

    /// Sends the whole folder and returns what to write in Apple's. An empty folder name disconnects it.
    /// `write` says that a person agreed to put notes from the tablet in the folder.
    func notes(folder: String, write: Bool, _ items: [NoteRow]) async throws -> [NoteChange] {
        struct Body: Encodable { var folder: String; var write: Bool; var items: [NoteRow] }
        /// A tablet older than 0.29 shows notes and asks for nothing.
        struct Answer: Decodable { var changes: [NoteChange]? }
        return try JSONDecoder().decode(Answer.self, from: await post("api/mac/notes", Body(folder: folder, write: write, items: items))).changes ?? []
    }

    /// Returns the ids of the pictures the hub does not have yet.
    func photos(_ items: [PhotoRow]) async throws -> [String] {
        struct Answer: Decodable { var missing: [String] }
        return try JSONDecoder().decode(Answer.self, from: await post("api/mac/photos", ["items": items])).missing
    }

    func photo(_ id: String, _ jpeg: Data) async throws {
        let safe = id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        _ = try await send("PUT", "api/mac/photo?id=\(safe)", jpeg, "application/octet-stream")
    }

    private func post<T: Encodable>(_ path: String, _ body: T) async throws -> Data {
        try await send("POST", path, JSONEncoder().encode(body), "application/json")
    }

    private func send(_ method: String, _ path: String, _ body: Data?, _ type: String) async throws -> Data {
        guard base.host == "127.0.0.1" || Self.tailscaleIsOn() else { throw Problem("Tailscale is off on this Mac.") }
        var r = URLRequest(url: URL(string: base.absoluteString + "/" + path)!)
        r.httpMethod = method
        r.httpBody = body
        r.setValue(type, forHTTPHeaderField: "Content-Type")
        r.setValue("1", forHTTPHeaderField: "X-Hub")
        if let token { r.setValue("hub_device=\(token)", forHTTPHeaderField: "Cookie") }
        let data: Data, answer: URLResponse
        do { (data, answer) = try await session.data(for: r) } catch { throw Problem("The tablet did not answer. This Mac will keep trying.") }
        switch (answer as? HTTPURLResponse)?.statusCode {
        case 200: return data
        case 401: throw Problem("The tablet no longer knows this Mac. Pair it again.")
        default:
            struct Why: Decodable { var error: String }
            throw Problem((try? JSONDecoder().decode(Why.self, from: data).error) ?? "The tablet gave an unexpected answer.")
        }
    }

    /// Never follow a redirect: it could carry the household's data somewhere else.
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}
