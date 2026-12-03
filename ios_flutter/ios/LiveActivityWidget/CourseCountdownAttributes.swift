import Foundation
#if canImport(ActivityKit)
import ActivityKit

/// 课前倒计时 Live Activity 数据契约（主 App 与 Widget Extension 共享）。
/// 纯本地驱动，不依赖 APNs 远程推送。
@available(iOS 16.2, *)
struct CourseCountdownAttributes: ActivityAttributes {
  public struct ContentState: Codable, Hashable {
    var courseName: String
    var room: String
    var startClock: String
    var startTimestampMs: Int64

    var targetDate: Date {
      Date(timeIntervalSince1970: TimeInterval(startTimestampMs) / 1000.0)
    }
  }

  var courseId: String
}
#endif
