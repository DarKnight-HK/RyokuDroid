import 'package:flutter/services.dart';

class App {
  App(this.label, this.pkg, this.icon);
  final String label;
  final String pkg;
  final Uint8List icon;
}

class Native {
  static const _ch = MethodChannel('ryoku/native');
  static final _handlers = <String, VoidCallback>{};

  /// Native → Dart events: 'home' (home key on home), 'shown' (lock visible).
  static void on(String event, VoidCallback cb) {
    _handlers[event] = cb;
    _ch.setMethodCallHandler((call) async => _handlers[call.method]?.call());
  }

  static Future<int> appsVersion() async => await _ch.invokeMethod<int>('appsVersion') ?? 0;

  static Future<List<App>> apps() async {
    final raw = await _ch.invokeListMethod<Map>('apps') ?? [];
    return [for (final m in raw) App(m['label'] as String, m['pkg'] as String, m['icon'] as Uint8List)];
  }

  static Future<void> launch(String pkg) => _ch.invokeMethod('launch', {'pkg': pkg});
  static Future<void> info(String pkg) => _ch.invokeMethod('info', {'pkg': pkg});
  static Future<void> shade() => _ch.invokeMethod('shade');
  static Future<void> unlock() => _ch.invokeMethod('unlock');
  static Future<String?> pickImage(String name) => _ch.invokeMethod<String>('pickImage', {'name': name});
  static Future<bool> setLock(bool on) async => await _ch.invokeMethod<bool>('setLock', {'on': on}) ?? false;
  static Future<bool> overlayOk() async => await _ch.invokeMethod<bool>('overlayOk') ?? false;
  static Future<void> requestOverlay() => _ch.invokeMethod('requestOverlay');

  /// Auto depth cutout for any wallpaper; throws the native message on failure.
  static Future<(String, List<double>)> cutDepth(String path) async {
    try {
      final m = await _ch.invokeMapMethod<String, dynamic>('cutDepth', {'path': path});
      return (m!['path'] as String, (m['rows'] as List).cast<double>());
    } on PlatformException catch (e) {
      throw e.message ?? 'depth cut failed';
    }
  }

  static Future<void> previewLock() => _ch.invokeMethod('previewLock');

  static Future<(String, int)> net() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('net');
    return ((m?['kind'] as String?) ?? 'none', (m?['level'] as int?) ?? 0);
  }

  static Future<(int, bool)> battery() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('battery');
    return ((m?['level'] as int?) ?? 0, (m?['charging'] as bool?) ?? false);
  }
}
