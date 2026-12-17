import SwiftUI

@main
struct GroschenApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeView()
                // Compose draws edge to edge and handles safe areas and the keyboard itself.
                .ignoresSafeArea()
        }
    }
}
