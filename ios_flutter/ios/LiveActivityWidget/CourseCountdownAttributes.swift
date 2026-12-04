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
    /// `true` 表示已在上课中（`startClock` / `startTimestampMs` 指向下课时刻），
    /// `false` 表示课前提醒（两者指向开课时刻）。
    /// Widget 依据该字段切换「开课 / 下课」「距上课 / 距下课」「课前提醒 / 正在上课」三处文案。
    var isInClass: Bool = false

    var targetDate: Date {
      Date(timeIntervalSince1970: TimeInterval(startTimestampMs) / 1000.0)
    }
  }

  var courseId: String
}
#endif
