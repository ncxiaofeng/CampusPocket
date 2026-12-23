import Flutter
import UIKit

class SceneDelegate: FlutterSceneDelegate {
  /// 冷启动时牢记 `campuspocket://parcel/...` 深链，等待 Dart 侧 `getInitialLink` 消费。
  override func scene(
    _ scene: UIScene,
    willConnectTo session: UISceneSession,
    options connectionOptions: UIScene.ConnectionOptions
  ) {
    for context in connectionOptions.urlContexts {
      _ = AppDelegate.handleParcelURL(context.url)
    }
    super.scene(scene, willConnectTo: session, options: connectionOptions)
  }

  /// 运行中收到 `campuspocket://` 深链时由原生接管并转发给 Dart。
  override func scene(
    _ scene: UIScene,
    openURLContexts URLContexts: Set<UIOpenURLContext>
  ) {
    var handled = false
    for context in URLContexts {
      if AppDelegate.handleParcelURL(context.url) {
        handled = true
      }
    }
    if !handled {
      super.scene(scene, openURLContexts: URLContexts)
    }
  }
}
