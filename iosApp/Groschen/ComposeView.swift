import SwiftUI
import UIKit
import GroschenShared

/// Hosts the Compose Multiplatform UI from the shared framework.
struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        let options = DebugLaunchOptions.read()
        return MainViewControllerKt.MainViewController(
            debugStartRoute: options.startRoute,
            debugKeychainSelfCheck: options.keychainSelfCheck
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

/// Launch arguments for the CI simulator run. Release builds never read them.
///   -groschenStartRoute <route>   opens one of the GroschenDestination routes
///   -groschenKeychainSelfCheck    writes, reads and deletes one Keychain test entry
private enum DebugLaunchOptions {
    static func read() -> (startRoute: String?, keychainSelfCheck: Bool) {
        #if DEBUG
        let arguments = ProcessInfo.processInfo.arguments
        var route: String?
        if let index = arguments.firstIndex(of: "-groschenStartRoute"), index + 1 < arguments.count {
            route = arguments[index + 1]
        }
        return (route, arguments.contains("-groschenKeychainSelfCheck"))
        #else
        return (nil, false)
        #endif
    }
}
