import SwiftUI
import WidgetKit
#if canImport(ActivityKit)
import ActivityKit

@available(iOS 16.2, *)
struct CourseLiveActivityWidget: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: CourseCountdownAttributes.self) { context in
      // 锁屏 / 通知横幅视图
      HStack(spacing: 12) {
        VStack(alignment: .leading, spacing: 4) {
          Text(context.state.courseName)
            .font(.headline)
            .lineLimit(1)
          Text(
            "\(context.state.startClock) \(CourseLiveActivityWidget.subtitleSuffix(for: context.state)) · \(context.state.room)"
          )
            .font(.subheadline)
            .foregroundColor(.secondary)
            .lineLimit(1)
        }
        Spacer()
        VStack(alignment: .trailing, spacing: 2) {
          Text(CourseLiveActivityWidget.countdownCaption(for: context.state))
            .font(.caption2)
            .foregroundColor(.secondary)
          Text(timerInterval: Date()...max(Date(), context.state.targetDate), countsDown: true)
            .font(.title3.monospacedDigit().bold())
            .foregroundColor(.teal)
        }
      }
      .padding(.horizontal, 16)
      .padding(.vertical, 12)
      .activityBackgroundTint(Color(.systemBackground).opacity(0.92))
      .activitySystemActionForegroundColor(.teal)
    } dynamicIsland: { context in
      DynamicIsland {
        // 灵动岛展开态
        DynamicIslandExpandedRegion(.leading) {
          Label(
            CourseLiveActivityWidget.expandedLeadingTitle(for: context.state),
            systemImage: "book.closed.fill"
          )
            .font(.caption.weight(.semibold))
            .foregroundColor(.teal)
        }
        DynamicIslandExpandedRegion(.trailing) {
          Text(timerInterval: Date()...max(Date(), context.state.targetDate), countsDown: true)
            .font(.headline.monospacedDigit())
            .foregroundColor(.teal)
        }
        DynamicIslandExpandedRegion(.bottom) {
          HStack {
            VStack(alignment: .leading, spacing: 2) {
              Text(context.state.courseName)
                .font(.subheadline.weight(.semibold))
                .lineLimit(1)
              Text("\(context.state.startClock) · \(context.state.room)")
                .font(.caption)
                .foregroundColor(.secondary)
                .lineLimit(1)
            }
            Spacer()
          }
        }
      } compactLeading: {
        // 灵动岛紧凑态左侧
        Image(systemName: "book.closed.fill")
          .foregroundColor(.teal)
      } compactTrailing: {
        // 灵动岛紧凑态右侧（系统原生倒计时，无需每秒跨进程刷新）
        Text(timerInterval: Date()...max(Date(), context.state.targetDate), countsDown: true)
          .font(.caption2.monospacedDigit().weight(.semibold))
          .foregroundColor(.teal)
          .frame(maxWidth: 52)
      } minimal: {
        // 多活动共存时的极简态
        Image(systemName: "clock.fill")
          .foregroundColor(.teal)
      }
    }
  }

  /// 副标题后缀：上课中为「下课」，课前提醒为「开课」。
  private static func subtitleSuffix(for state: CourseCountdownAttributes.ContentState) -> String {
    state.isInClass ? "下课" : "开课"
  }

  /// 倒计时标签：上课中为「距下课」，课前提醒为「距上课」。
  private static func countdownCaption(for state: CourseCountdownAttributes.ContentState) -> String {
    state.isInClass ? "距下课" : "距上课"
  }

  /// 灵动岛展开态左上角标题：上课中为「正在上课」，课前提醒为「课前提醒」。
  private static func expandedLeadingTitle(for state: CourseCountdownAttributes.ContentState) -> String {
    state.isInClass ? "正在上课" : "课前提醒"
  }
}

@available(iOS 16.2, *)
@main
struct CourseLiveActivityWidgetBundle: WidgetBundle {
  var body: some Widget {
    CourseLiveActivityWidget()
  }
}
#endif
