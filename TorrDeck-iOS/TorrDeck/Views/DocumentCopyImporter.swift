import Foundation
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

enum DocumentCopyImportHelper {
    /// 读取由 UIDocumentPickerViewController(asCopy: true) 导入的本地文件，
    /// 读取完毕后自动清理位于临时目录中的副本（避免含明文凭证的备份文件残留在 tmp）。
    static func readDataAndCleanupTemporaryCopy(
        from url: URL,
        temporaryDirectory: URL = FileManager.default.temporaryDirectory,
        fileManager: FileManager = .default
    ) throws -> Data {
        let scoped = url.startAccessingSecurityScopedResource()
        defer {
            if scoped {
                url.stopAccessingSecurityScopedResource()
            }
            if isInsideTemporaryDirectory(url, temporaryDirectory: temporaryDirectory) {
                try? fileManager.removeItem(at: url)
            }
        }
        return try Data(contentsOf: url)
    }

    static func isInsideTemporaryDirectory(
        _ url: URL,
        temporaryDirectory: URL = FileManager.default.temporaryDirectory
    ) -> Bool {
        let fileComponents = url.resolvingSymlinksInPath().standardizedFileURL.pathComponents
        let tempComponents = temporaryDirectory.resolvingSymlinksInPath().standardizedFileURL.pathComponents
        guard !tempComponents.isEmpty, fileComponents.count > tempComponents.count else {
            return false
        }
        return zip(tempComponents, fileComponents).allSatisfy(==)
    }
}

#if canImport(UIKit)
struct DocumentCopyPicker: UIViewControllerRepresentable {
    let contentTypes: [UTType]
    let allowsMultipleSelection: Bool
    let onPick: @MainActor ([URL]) -> Void
    let onCancel: @MainActor () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onPick: onPick, onCancel: onCancel)
    }

    func makeUIViewController(context: Context) -> UIDocumentPickerViewController {
        let picker = UIDocumentPickerViewController(
            forOpeningContentTypes: contentTypes,
            asCopy: true
        )
        picker.allowsMultipleSelection = allowsMultipleSelection
        picker.shouldShowFileExtensions = true
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIDocumentPickerViewController, context: Context) {
        context.coordinator.onPick = onPick
        context.coordinator.onCancel = onCancel
    }

    @MainActor
    final class Coordinator: NSObject, UIDocumentPickerDelegate {
        var onPick: @MainActor ([URL]) -> Void
        var onCancel: @MainActor () -> Void

        init(
            onPick: @escaping @MainActor ([URL]) -> Void,
            onCancel: @escaping @MainActor () -> Void
        ) {
            self.onPick = onPick
            self.onCancel = onCancel
        }

        func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
            onPick(urls)
        }

        func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) {
            onCancel()
        }
    }
}

private struct DocumentCopyImporterModifier: ViewModifier {
    @Binding var isPresented: Bool
    let allowedContentTypes: [UTType]
    let allowsMultipleSelection: Bool
    let onCompletion: @MainActor ([URL]) -> Void

    func body(content: Content) -> some View {
        content
            .background {
                Color.clear
                    .sheet(isPresented: $isPresented) {
                        DocumentCopyPicker(
                            contentTypes: allowedContentTypes,
                            allowsMultipleSelection: allowsMultipleSelection,
                            onPick: { urls in
                                isPresented = false
                                onCompletion(urls)
                            },
                            onCancel: {
                                isPresented = false
                            }
                        )
                        .ignoresSafeArea()
                    }
            }
    }
}

extension View {
    /// 使用 UIKit 的 UIDocumentPickerViewController(asCopy: true) 导入文件副本。
    /// 相比 SwiftUI 原生 `.fileImporter`（asCopy: false，原位打开），
    /// 可避免证书重签导致 Bundle ID 与 application-identifier 不一致时系统静默拒绝回调的问题。
    func documentCopyImporter(
        isPresented: Binding<Bool>,
        allowedContentTypes: [UTType],
        allowsMultipleSelection: Bool = false,
        onCompletion: @escaping @MainActor ([URL]) -> Void
    ) -> some View {
        modifier(
            DocumentCopyImporterModifier(
                isPresented: isPresented,
                allowedContentTypes: allowedContentTypes,
                allowsMultipleSelection: allowsMultipleSelection,
                onCompletion: onCompletion
            )
        )
    }
}
#endif
