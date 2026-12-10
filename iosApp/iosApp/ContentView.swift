import SwiftUI
import ComposeApp

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(
            namespace: DebugLaunch.namespace,
            faults: DebugLaunch.faults,
            relayUrl: DebugLaunch.relayUrl,
            relayToken: DebugLaunch.relayToken,
            fakeSession: DebugLaunch.fakeSession,
            checkinInFakeSession: DebugLaunch.checkinInTestSession,
            envelopeFixture: DebugLaunch.envelopeFixture
        )
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

struct ContentView: View {
    var body: some View {
        ComposeView()
            .ignoresSafeArea()
    }
}
