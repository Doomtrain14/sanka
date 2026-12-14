import SwiftUI
import UIKit

/// Code entry that auto-inserts hyphens (XXX-XXXX-XXXX) while keeping the caret right after the
/// character just typed. SwiftUI's TextField can't reposition the caret when a binding rewrites its
/// text, which left the caret before the newly typed character and scrambled subsequent input.
struct SankaCodeField: UIViewRepresentable {
    @Binding var text: String
    var placeholder: String
    var allowLinks: Bool
    var onSubmit: (() -> Void)? = nil

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UITextField {
        let field = UITextField()
        field.delegate = context.coordinator
        field.placeholder = placeholder
        field.text = text
        field.autocapitalizationType = .allCharacters
        field.autocorrectionType = .no
        field.spellCheckingType = .no
        field.smartDashesType = .no
        field.smartQuotesType = .no
        field.smartInsertDeleteType = .no
        field.keyboardType = allowLinks ? .URL : .asciiCapable
        field.returnKeyType = onSubmit == nil ? .done : .join
        field.clearButtonMode = .whileEditing
        field.font = UIFont.monospacedSystemFont(ofSize: 17, weight: .semibold)
        field.adjustsFontSizeToFitWidth = true
        field.minimumFontSize = 12
        field.textColor = .label
        field.setContentHuggingPriority(.defaultLow, for: .horizontal)
        field.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return field
    }

    func updateUIView(_ field: UITextField, context: Context) {
        context.coordinator.parent = self
        if field.text != text {
            field.text = text
        }
    }

    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: SankaCodeField

        init(_ parent: SankaCodeField) {
            self.parent = parent
        }

        func textField(_ field: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
            let current = (field.text ?? "") as NSString
            guard range.location + range.length <= current.length else { return false }
            let raw = current.replacingCharacters(in: range, with: string)
            let caret = range.location + (string as NSString).length
            let result = SankaFormatting.formatCodeKeepingCaret(raw, caret: caret, allowLinks: parent.allowLinks)
            field.text = result.text
            if let pos = field.position(from: field.beginningOfDocument, offset: result.caret) {
                field.selectedTextRange = field.textRange(from: pos, to: pos)
            }
            parent.text = result.text
            return false
        }

        func textFieldShouldClear(_ field: UITextField) -> Bool {
            parent.text = ""
            return true
        }

        func textFieldShouldReturn(_ field: UITextField) -> Bool {
            if let onSubmit = parent.onSubmit {
                onSubmit()
            } else {
                field.resignFirstResponder()
            }
            return true
        }
    }
}
