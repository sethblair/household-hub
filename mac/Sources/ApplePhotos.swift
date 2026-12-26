import AppKit
import Photos

/// Reads one album. Pictures are made smaller first, which also leaves out where they were taken.
final class ApplePhotos {
    private let most = 500
    private let side: CGFloat = 1920

    func allow() async throws {
        let s = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        guard s == .authorized || s == .limited else { throw Problem("Allow Photos in System Settings, Privacy & Security.") }
    }

    func albums() -> [Choice] {
        var out: [Choice] = []
        PHAssetCollection.fetchAssetCollections(with: .album, subtype: .any, options: nil).enumerateObjects { a, _, _ in
            let shared = a.assetCollectionSubtype == .albumCloudShared
            out.append(Choice(id: a.localIdentifier, name: (a.localizedTitle ?? "Untitled") + (shared ? " (shared)" : "")))
        }
        return out.sorted { $0.name < $1.name }
    }

    func sync(album id: String, with hub: HubClient) async throws {
        let s = PHPhotoLibrary.authorizationStatus(for: .readWrite)
        guard s == .authorized || s == .limited else { throw Problem("Allow Photos in System Settings, Privacy & Security.") }
        guard let album = PHAssetCollection.fetchAssetCollections(withLocalIdentifiers: [id], options: nil).firstObject else { throw Problem("That album is no longer in Photos.") }
        let o = PHFetchOptions()
        o.predicate = NSPredicate(format: "mediaType == %d", PHAssetMediaType.image.rawValue)
        o.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        o.fetchLimit = most
        var assets: [String: PHAsset] = [:]
        var rows: [PhotoRow] = []
        PHAsset.fetchAssets(in: album, options: o).enumerateObjects { a, _, _ in
            // An edited picture counts as a new one.
            let key = "\(a.localIdentifier)@\(Int(a.modificationDate?.timeIntervalSince1970 ?? 0))"
            assets[key] = a
            rows.append(PhotoRow(id: key, w: a.pixelWidth, h: a.pixelHeight, at: Int64((a.creationDate?.timeIntervalSince1970 ?? 0) * 1000)))
        }
        let missing = try await hub.photos(rows)
        if missing.isEmpty { return }
        var failed = 0
        for (n, key) in missing.enumerated() {
            guard let a = assets[key], let jpeg = await jpeg(a) else { failed += 1; continue }
            try await hub.photo(key, jpeg)
            // Show the first ones while the rest are still on their way.
            if n % 25 == 24 { _ = try await hub.photos(rows) }
        }
        _ = try await hub.photos(rows)
        if failed > 0 { throw Problem("\(failed) pictures could not be read yet. This Mac will try again.") }
    }

    private func jpeg(_ a: PHAsset) async -> Data? {
        let o = PHImageRequestOptions()
        o.isNetworkAccessAllowed = true
        o.deliveryMode = .highQualityFormat
        o.resizeMode = .exact
        let shrink = min(1, side / CGFloat(max(a.pixelWidth, a.pixelHeight, 1)))
        let size = CGSize(width: CGFloat(a.pixelWidth) * shrink, height: CGFloat(a.pixelHeight) * shrink)
        let image: NSImage? = await withCheckedContinuation { c in
            PHImageManager.default().requestImage(for: a, targetSize: size, contentMode: .aspectFit, options: o) { i, _ in c.resume(returning: i) }
        }
        guard let cg = image?.cgImage(forProposedRect: nil, context: nil, hints: nil) else { return nil }
        return NSBitmapImageRep(cgImage: cg).representation(using: .jpeg, properties: [.compressionFactor: 0.8])
    }
}
