import UIKit

/// The person being replayed: their PhotoPin, the same size as on the map, with what they were doing
/// at that moment in a small badge on the head's upper-right rim (stepping, rolling or still) and
/// the speed in a capsule beside it, and a sonar pulse round the head while they move. A view over
/// the map, so it moves every frame without touching the map's sources; its `center` is the pin's
/// tip (like the map's pins).
final class ReplayMarkerView: UIView {
    /// The PhotoPin without a speed chip (82 x 86 design units).
    private static let pinSize = CGSize(width: 82 * PhotoPinRenderer.pinScale, height: 86 * PhotoPinRenderer.pinScale)
    /// Room either side of the pin for the speed capsule.
    private static let side: CGFloat = 64
    private let headCenter: CGPoint
    private let headRadius: CGFloat
    private let badgeCenter: CGPoint
    private let badgeRadius: CGFloat = 10

    private let pinView = UIImageView()
    private let pulse = CAShapeLayer()
    private let chip = UIView()
    private let speedLabel = UILabel()
    private let badge = UIImageView()
    private var badges: [String: UIImage] = [:]
    private(set) var activity = ""
    private var speedKmh: Int?

    override init(frame: CGRect) {
        let s = PhotoPinRenderer.pinScale
        headCenter = CGPoint(x: Self.side + 41 * s, y: 45 * s)
        headRadius = 23 * s
        let angle = 40.0 * Double.pi / 180
        badgeCenter = CGPoint(x: headCenter.x + headRadius * CGFloat(cos(angle)), y: headCenter.y - headRadius * CGFloat(sin(angle)))
        super.init(frame: CGRect(x: 0, y: 0, width: Self.pinSize.width + Self.side * 2, height: Self.pinSize.height))
        layer.anchorPoint = CGPoint(x: 0.5, y: 1)
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        clipsToBounds = false

        pulse.frame = CGRect(x: headCenter.x - headRadius, y: headCenter.y - headRadius, width: headRadius * 2, height: headRadius * 2)
        pulse.path = UIBezierPath(ovalIn: pulse.bounds).cgPath
        pulse.fillColor = UIColor.clear.cgColor
        pulse.lineWidth = 2.4
        layer.addSublayer(pulse)

        pinView.frame = CGRect(origin: CGPoint(x: Self.side, y: 0), size: Self.pinSize)
        addSubview(pinView)

        chip.backgroundColor = UIColor(hexString: "#21252B").withAlphaComponent(0.94)
        chip.layer.cornerRadius = badgeRadius
        chip.layer.borderWidth = 1
        chip.layer.borderColor = UIColor.white.withAlphaComponent(0.43).cgColor
        chip.addSubview(speedLabel)
        addSubview(chip)

        // The badge image has a small margin around its white ring.
        let size = badgeRadius * 2 * 8.4 / 7.9
        badge.frame = CGRect(x: badgeCenter.x - size / 2, y: badgeCenter.y - size / 2, width: size, height: size)
        addSubview(badge)
        setActivity("stationary", speedKmh: nil)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) is not supported") }

    /// The person's PhotoPin (drawn without its own badge).
    func setPin(_ image: UIImage?) {
        pinView.image = image
    }

    /// Activity bucket (walking, running, driving, stationary) and current speed.
    func setActivity(_ bucket: String, speedKmh: Int?) {
        let moving = bucket != "stationary"
        let speed = moving ? speedKmh.flatMap { $0 >= 1 ? $0 : nil } : nil
        if bucket != activity {
            activity = bucket
            badge.image = badges[bucket] ?? {
                let img = PhotoPinRenderer.renderActivityBadge(bucket)
                badges[bucket] = img
                return img
            }()
            pulse.strokeColor = UIColor(hexString: SankaColors.activityHex(bucket)).cgColor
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
            .font: UIFont.systemFont(ofSize: 12, weight: .bold), .foregroundColor: UIColor.white
        ])
        text.append(NSAttributedString(string: " km/h", attributes: [
            .font: UIFont.systemFont(ofSize: 9, weight: .bold), .foregroundColor: UIColor.white.withAlphaComponent(0.84)
        ]))
        speedLabel.attributedText = text
        speedLabel.sizeToFit()
        let textLeft = badgeRadius + 4
        let h = badgeRadius * 2
        // The capsule starts under the badge and runs to the right of it.
        chip.frame = CGRect(x: badgeCenter.x, y: badgeCenter.y - h / 2, width: textLeft + speedLabel.bounds.width + 7, height: h)
        speedLabel.frame.origin = CGPoint(x: textLeft, y: (h - speedLabel.bounds.height) / 2)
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
        grow.toValue = (headRadius + 14) / headRadius
        let fade = CABasicAnimation(keyPath: "opacity")
        fade.fromValue = 0.75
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
            hop.toValue = activity == "running" ? -2.4 : -2.0
            hop.duration = 0.5 / hz
            hop.autoreverses = true
            hop.repeatCount = .infinity
            hop.timingFunction = CAMediaTimingFunction(name: .easeOut)
            badge.layer.add(hop, forKey: "step")
        default:
            let roll = CAKeyframeAnimation(keyPath: "transform.translation.x")
            roll.values = [0, 1.3, 0, -1.3, 0]
            roll.duration = 1 / 0.9
            roll.repeatCount = .infinity
            badge.layer.add(roll, forKey: "roll")
            let bump = CABasicAnimation(keyPath: "transform.translation.y")
            bump.fromValue = 0
            bump.toValue = -0.6
            bump.duration = 0.5 / 3.6
            bump.autoreverses = true
            bump.repeatCount = .infinity
            badge.layer.add(bump, forKey: "bump")
        }
    }
}
