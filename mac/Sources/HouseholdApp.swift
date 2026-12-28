import ServiceManagement
import SwiftUI

@main
struct HouseholdApp: App {
    @NSApplicationDelegateAdaptor(Keep.self) private var keep
    @StateObject private var model = Model()
    @Environment(\.openWindow) private var openWindow

    var body: some Scene {
        Window("Household", id: "main") { MainView(model: model) }.windowResizability(.contentSize)
        MenuBarExtra("Household", systemImage: "house") {
            Button("Open Household") { openWindow(id: "main"); NSApp.activate(ignoringOtherApps: true) }
            Button("Quit") { NSApp.terminate(nil) }
        }
    }
}

/// Closing the window leaves the app running in the menu bar.
final class Keep: NSObject, NSApplicationDelegate {
    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { false }
}

struct MainView: View {
    @ObservedObject var model: Model
    @State private var code = ""
    @State private var atLogin = SMAppService.mainApp.status == .enabled

    var body: some View {
        Form {
            if model.paired {
                ForEach(Part.allCases) { PartView(model: model, part: $0) }
                Section {
                    Toggle("Open when I log in", isOn: $atLogin).onChange(of: atLogin) { _, on in
                        do { if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() } } catch { atLogin = SMAppService.mainApp.status == .enabled }
                    }
                    Button("Disconnect from the tablet") { model.unpair() }
                }
            } else {
                Section {
                    TextField("Address", text: $model.address, prompt: Text("http://100.x.y.z:8420"))
                    TextField("Code", text: $code, prompt: Text("8 digits"))
                    Button("Connect") { Task { await model.pair(code); code = "" } }.disabled(model.address.isEmpty || code.isEmpty)
                } footer: {
                    Text("On the tablet, open Settings, then Screens and backup, then Manage, and tap Add a screen. Tailscale must be on here too.")
                }
            }
            if !model.message.isEmpty { Text(model.message).foregroundStyle(.secondary) }
        }
        .formStyle(.grouped)
        .frame(width: 460)
        .fixedSize(horizontal: false, vertical: true)
    }
}

struct PartView: View {
    @ObservedObject var model: Model
    let part: Part
    @State private var asking = false

    var body: some View {
        Section {
            if let list = model.choices[part] {
                Picker(part.title, selection: Binding(get: { model.chosen[part] ?? "" }, set: { model.choose(part, $0.isEmpty ? nil : $0) })) {
                    Text("None").tag("")
                    ForEach(list) { Text($0.name).tag($0.id) }
                    if let id = model.chosen[part], !list.contains(where: { $0.id == id }) { Text("No longer there").tag(id) }
                }
            } else {
                LabeledContent(part.title) { Button(model.chosen[part] == nil ? "Choose…" : "Change…") { Task { await model.look(part) } } }
            }
            if part == .notes, model.chosen[part] != nil {
                Toggle("Add notes from the tablet", isOn: Binding(get: { model.writesNotes }, set: { if $0 { asking = true } else { model.writeNotes(false) } }))
                    .alert("Add notes from the tablet to this folder?", isPresented: $asking) {
                        Button("Add them") { model.writeNotes(true) }
                        Button("Cancel", role: .cancel) {}
                    } message: {
                        Text("Notes written on the tablet will be added to this folder, and changes to plain notes go both ways. Anyone you share it with will see them.")
                    }
            }
            if let s = model.status[part] { Text(s).foregroundStyle(.secondary) }
        } footer: { Text(part.detail) }
    }
}
