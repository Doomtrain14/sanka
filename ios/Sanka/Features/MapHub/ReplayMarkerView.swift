import UIKit

/// The dot of a journey replay: the activity badge (walk, run, drive, stop) stepping or rolling
/// with a sonar pulse, and the speed at that moment in a chip beside it. A view over the map, so it
/// moves every frame without touching the map's sources; its `center` is the badge center.
final class ReplayMarkerView: UIView {
    private let radius: CGFloat = 16
    private let halo = CAShapeLayer()
    private let pulse = CAShapeLayer()
    private let chip = UIView()
    private let speedLabel = UILabel()
    private let badge = UIImageView()
    private var badges: [String: UIImage] = [:]
    private(set) var activity = ""
    private var speedKmh: Int?

    override init(frame: CGRect) {
        super.init(frame: CGRect(x: 0, y: 0, width: 68, height: 68))
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        clipsToBounds = false
        let mid = CGPoint(x: bounds.midX, y: bounds.midY)

        halo.path = UIBezierPath(arcCenter: mid, radius: radius + 5, startAngle: 0, endAngle: .pi * 2, clockwise: true).cgPath
        layer.addSublayer(halo)

        pulse.frame = bounds
        pulse.path = UIBezierPath(arcCenter: mid, radius: radius, startAngle: 0, endAngle: .pi * 2, clockwise: true).cgPath
        pulse.fillColor = UIColor.clear.cgColor
        pulse.lineWidth = 2.4
        layer.addSublayer(pulse)

        chip.backgroundColor = UIColor(hexString: "#21252B").withAlphaComponent(0.94)
        chip.layer.cornerRadius = 12.5
        chip.layer.borderWidth = 1
        chip.layer.borderColor = UIColor.white.withAlphaComponent(0.43).cgColor
        chip.addSubview(speedLabel)
        addSubview(chip)

        // The badge image has a small margin around its white ring.
        let side = radius * 2 * 8.4 / 7.9
        badge.frame = CGRect(x: mid.x - side / 2, y: mid.y - side / 2, width: side, height: side)
        addSubview(badge)
        setActivity("stationary", speedKmh: nil)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }

    /// Activity bucket (walking, running, driving, stationary) and current speed.
    func setActivity(_ bucket: String, speedKmh: Int?) {
        let moving = bucket != "stationary"
        let speed = moving ? speedKmh.flatMap { $0 >= 1 ? $0 : nil } : nil
        if bucket != activity {
            activity = bucket
            let color = UIColor(hexString: SankaColors.activityHex(bucket))
            badge.image = badges[bucket] ?? {
                let img = PhotoPinRenderer.renderActivityBadge(bucket)
                badges[bucket] = img
                return img
            }()
            halo.fillColor = color.withAlphaComponent(0.24).cgColor
            pulse.strokeColor = color.cgColor
            restartAnimations()
        }
        if speed != self.speedKmh {
            self.speedKmh = speed
            layoutChip()
        }
    }

    private func layoutChip() {
        guard let speed = speedKmh else {
            chip.isHidden = true
            return
        }
        let text = NSMutableAttributedString(string: "\(speed)", attributes: [
            .font: UIFont.systemFont(ofSize: 13.5, weight: .bold), .foregroundColor: UIColor.white
        ])
        text.append(NSAttributedString(string: " km/h", attributes: [
            .font: UIFont.systemFont(ofSize: 10, weight: .bold), .foregroundColor: UIColor.white.withAlphaComponent(0.84)
        ]))
        speedLabel.attributedText = text
        speedLabel.sizeToFit()
        let textLeft = radius + 6
        // The chip starts under the badge and runs to the right of it.
        chip.frame = CGRect(x: bounds.midX, y: bounds.midY - 12.5, width: textLeft + speedLabel.bounds.width + 10, height: 25)
        speedLabel.frame.origin = CGPoint(x: textLeft, y: (25 - speedLabel.bounds.height) / 2)
        chip.isHidden = false
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil { restartAnimations() }
    }

    /// Walking and running step, driving rolls; a stop stays still. Core Animation runs these off
    /// the main thread.
    private func restartAnimations() {
        badge.layer.removeAllAnimations()
        pulse.removeAllAnimations()
        let moving = activity != "stationary"
        pulse.isHidden = !moving
        guard moving else { return }

        let grow = CABasicAnimation(keyPath: "transform.scale")
        grow.fromValue = 1
        grow.toValue = (radius + 16) / radius
        let fade = CABasicAnimation(keyPath: "opacity")
        fade.fromValue = 0.8
        fade.toValue = 0
        let sonar = CAAnimationGroup()
        sonar.animations = [grow, fade]
        sonar.duration = 1.6
        sonar.repeatCount = .infinity
        pulse.add(sonar, forKey: "sonar")

        switch activity {
        case "walking", "running":
            let hz = activity == "running" ? 2.9 : 1.8
            let hop = CABasicAnimation(keyPath: "transform.translation.y")
            hop.fromValue = 0
            hop.toValue = activity == "running" ? -3.2 : -2.6
            hop.duration = 0.5 / hz
            hop.autoreverses = true
            hop.repeatCount = .infinity
            hop.timingFunction = CAMediaTimingFunction(name: .easeOut)
            badge.layer.add(hop, forKey: "step")
        default:
            let roll = CAKeyframeAnimation(keyPath: "transform.translation.x")
            roll.values = [0, 1.8, 0, -1.8, 0]
            roll.duration = 1 / 0.9
            roll.repeatCount = .infinity
            badge.layer.add(roll, forKey: "roll")
            let bump = CABasicAnimation(keyPath: "transform.translation.y")
            bump.fromValue = 0
            bump.toValue = -0.8
            bump.duration = 0.5 / 3.6
            bump.autoreverses = true
            bump.repeatCount = .infinity
            badge.layer.add(bump, forKey: "bump")
        }
    }
}
