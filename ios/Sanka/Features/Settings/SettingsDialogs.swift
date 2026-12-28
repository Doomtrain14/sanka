import SwiftUI

struct SettingsAlertsModifier: ViewModifier {
    @ObservedObject var vm: SankaViewModel
    @Binding var confirmRemoveAvatar: Bool
    @Binding var confirmSignOut: Bool
    @Binding var confirmClearOlder: Bool
    @Binding var confirmWipe: Bool
    @Binding var confirmDeletePersonalBubble: BubbleDto?
    @Binding var showChangeUsername: Bool
    @Binding var newUsername: String
    @Binding var showDeleteAccount: Bool
    @Binding var deletePassword: String

    private var deleteBubblePresented: Binding<Bool> {
        Binding(get: { confirmDeletePersonalBubble != nil }, set: { if !$0 { confirmDeletePersonalBubble = nil } })
    }

    func body(content: Content) -> some View {
        let step1 = content
            .alert("Remove Profile Photo?", isPresented: $confirmRemoveAvatar) {
                Button("Cancel", role: .cancel) {}
                Button("Remove Photo", role: .destructive) {
                    Task { await vm.removeAvatar() }
                }
            } message: {
                Text("Your map pin will switch back to your initials until you add a new photo.")
            }
            .alert("Sign Out?", isPresented: $confirmSignOut) {
                Button("Cancel", role: .cancel) {}
                Button("Sign Out", role: .destructive) {
                    Task { await vm.logout() }
                }
            } message: {
                Text("Live location sharing will pause on this device until you sign back in.")
            }
            .alert("Clear History Older Than 7 Days?", isPresented: $confirmClearOlder) {
                Button("Cancel", role: .cancel) {}
                Button("Clear >7d", role: .destructive) {
                    Task { await vm.clearHistory(hoursAgo: 7 * 24) }
                }
            } message: {
                Text("This permanently deletes your recorded paths older than 7 days from the server.")
            }

        let step2 = step1
            .alert("Delete All Location History?", isPresented: $confirmWipe) {
                Button("Cancel", role: .cancel) {}
                Button("Delete All", role: .destructive) {
                    Task { await vm.clearHistory(hoursAgo: nil) }
                }
            } message: {
                Text("This permanently deletes all of your recorded walking and driving paths from the server.")
            }
            .alert(
                "Delete \(confirmDeletePersonalBubble?.name ?? "place alert")?",
                isPresented: deleteBubblePresented,
                presenting: confirmDeletePersonalBubble
            ) { doomed in
                Button("Cancel", role: .cancel) {}
                Button("Delete", role: .destructive) {
                    SankaHaptics.tap()
                    Task { await vm.deleteBubble(doomed.id) }
                }
            } message: { _ in
                Text("Its arrival and departure alerts stop. This can't be undone.")
            }

        return step2
            .alert("Change Username (One-Time)", isPresented: $showChangeUsername) {
                TextField("New username", text: $newUsername)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                Button("Cancel", role: .cancel) { newUsername = "" }
                Button("Change Username") {
                    let candidate = newUsername
                    newUsername = ""
                    Task { _ = await vm.changeUsernameOnce(candidate) }
                }
            } message: {
                Text("You can only change your @username once. Use 3–32 letters, numbers, _, ., or -.")
            }
            .alert("Permanently Delete Account?", isPresented: $showDeleteAccount) {
                if vm.currentUser?.hasPassword ?? true {
                    SecureField("Enter your password", text: $deletePassword)
                } else {
                    TextField("Type DELETE to confirm", text: $deletePassword)
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                }
                Button("Cancel", role: .cancel) { deletePassword = "" }
                Button("Delete Forever", role: .destructive) {
                    let input = deletePassword
                    let hasPw = vm.currentUser?.hasPassword ?? true
                    deletePassword = ""
                    Task {
                        if hasPw {
                            _ = await vm.deleteAccount(password: input)
                        } else {
                            _ = await vm.deleteAccount(password: "", confirm: input)
                        }
                    }
                }
            } message: {
                Text(
                    (vm.currentUser?.hasPassword ?? true)
                        ? "Enter your password to permanently erase your account, profile photo, location history, place alerts, and chats. Active App Store subscriptions should also be canceled in iOS Settings > Apple Account > Subscriptions."
                        : "Type DELETE to permanently erase your account, profile photo, location history, place alerts, and chats. Active App Store subscriptions should also be canceled in iOS Settings > Apple Account > Subscriptions."
                )
            }
    }
}
