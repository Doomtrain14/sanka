import AVFoundation
import SwiftUI
import UIKit

/// Full-screen camera scanner for Sanka group QR codes.
struct QRScannerSheet: View {
    let onScanned: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var errorText: String?
    @State private var pulse = false

    var body: some View {
        ZStack {
            QRCameraView(
                onCode: { value in
                    SankaHaptics.tap()
                    dismiss()
                    onScanned(value)
                },
                onError: { errorText = $0 }
            )
            .ignoresSafeArea()

            RoundedRectangle(cornerRadius: 30, style: .continuous)
                .stroke(.white.opacity(0.95), lineWidth: 4)
                .frame(width: 248, height: 248)
                .scaleEffect(pulse ? 1.03 : 0.98)
                .shadow(color: .black.opacity(0.35), radius: 12)
                .animation(.easeInOut(duration: 1.1).repeatForever(autoreverses: true), value: pulse)
                .onAppear { pulse = true }

            VStack {
                HStack {
                    Spacer()
                    Button {
                        dismiss()
                    } label: {
                        Image(systemName: "xmark")
                            .font(.body.weight(.bold))
                            .foregroundStyle(.white)
                            .frame(width: 44, height: 44)
                            .background(.black.opacity(0.45), in: Circle())
                    }
                    .accessibilityLabel("Close scanner")
                }
                .padding(16)
                Spacer()
                VStack(spacing: 6) {
                    Text(errorText ?? "Scan a Sanka group QR code")
                        .font(.sanka(16, weight: .semibold))
                    if errorText == nil {
                        Text("Ask the group owner to open Groups › Invite")
                            .font(.sanka(13))
                            .opacity(0.8)
                    }
                }
                .foregroundStyle(.white)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 20)
                .padding(.vertical, 14)
                .background(.black.opacity(0.5), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .padding(.bottom, 40)
            }
        }
        .background(Color.black.ignoresSafeArea())
    }
}

private struct QRCameraView: UIViewControllerRepresentable {
    let onCode: (String) -> Void
    let onError: (String) -> Void

    func makeUIViewController(context: Context) -> QRCameraController {
        let controller = QRCameraController()
        controller.onCode = onCode
        controller.onError = onError
        return controller
    }

    func updateUIViewController(_ controller: QRCameraController, context: Context) {
        controller.onCode = onCode
        controller.onError = onError
    }
}

private final class QRMetadataReceiver: NSObject, AVCaptureMetadataOutputObjectsDelegate {
    var handler: ((String) -> Void)?

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
        guard let value = (metadataObjects.first as? AVMetadataMachineReadableCodeObject)?.stringValue,
              !value.isEmpty else { return }
        handler?(value)
    }
}

final class QRCameraController: UIViewController {
    var onCode: ((String) -> Void)?
    var onError: ((String) -> Void)?

    private let session = AVCaptureSession()
    private let receiver = QRMetadataReceiver()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private var delivered = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        receiver.handler = { [weak self] value in
            Task { @MainActor in self?.deliver(value) }
        }
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            configureSession()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                Task { @MainActor in
                    if granted {
                        self?.configureSession()
                    } else {
                        self?.onError?("Camera access is off. Turn it on in Settings › Sanka to scan QR codes.")
                    }
                }
            }
        default:
            onError?("Camera access is off. Turn it on in Settings › Sanka to scan QR codes.")
        }
    }

    private func configureSession() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device),
              session.canAddInput(input) else {
            onError?("The camera isn't available on this device.")
            return
        }
        session.addInput(input)
        let output = AVCaptureMetadataOutput()
        guard session.canAddOutput(output) else {
            onError?("The camera isn't available on this device.")
            return
        }
        session.addOutput(output)
        output.setMetadataObjectsDelegate(receiver, queue: .main)
        output.metadataObjectTypes = [.qr]

        let layer = AVCaptureVideoPreviewLayer(session: session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer

        let captureSession = session
        DispatchQueue.global(qos: .userInitiated).async {
            captureSession.startRunning()
        }
    }

    private func deliver(_ value: String) {
        guard !delivered else { return }
        delivered = true
        onCode?(value)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        let captureSession = session
        if captureSession.isRunning {
            DispatchQueue.global(qos: .userInitiated).async {
                captureSession.stopRunning()
            }
        }
    }
}
