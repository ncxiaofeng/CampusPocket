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
          Text("\(context.state.startClock) 开课 · \(context.state.room)")
            .font(.subheadline)
            .foregroundColor(.secondary)
            .lineLimit(1)
        }
        Spacer()
        VStack(alignment: .trailing, spacing: 2) {
          Text("距上课")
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
          Label("课前提醒", systemImage: "book.closed.fill")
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
}

@available(iOS 16.2, *)
@main
struct CourseLiveActivityWidgetBundle: WidgetBundle {
  var body: some Widget {
    CourseLiveActivityWidget()
  }
}
#endif
