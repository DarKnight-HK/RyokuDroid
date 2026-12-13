import 'package:flutter/services.dart';

class App {
  App(this.label, this.pkg, this.icon, this.cat);
  final String label;
  final String pkg;
  final Uint8List icon;
  final int cat; // ApplicationInfo.category, -1 when the app doesn't declare one
}

class Notif {
  Notif(this.key, this.pkg, this.title, this.text, this.time, this.clearable, this.icon);
  final String key, pkg, title;
  final String? text;
  final DateTime time;
  final bool clearable;
  final Uint8List? icon;
}

class Media {
  Media(this.title, this.artist, this.pkg, this.playing, this.art);
  final String title, artist, pkg;
  final bool playing;
  final Uint8List? art;
}

class Sim {
  const Sim(this.slot, this.carrier, this.level, this.type, this.data);
  final int slot, level;
  final String carrier, type;
  final bool data;
  factory Sim.fromMap(Map<String, dynamic> m) =>
      Sim(m['slot'] as int, m['carrier'] as String, m['level'] as int, m['type'] as String, m['data'] as bool);
}

class Native {
  static const _ch = MethodChannel('ryoku/native');
  static final _handlers = <String, VoidCallback>{};
  static String? lastDbg;

  /// Native → Dart events: 'home' (home key on home), 'shown' (lock visible).
  static void on(String event, VoidCallback cb) {
    _handlers[event] = cb;
    _ch.setMethodCallHandler((call) async {
      if (call.method == 'hide') return onHide?.call((call.arguments as List).cast<String>());
      _handlers[call.method]?.call();
    });
  }

  /// adb setup: `am start -n dev.hex.ryoku_mobile/.MainActivity --esa hide pkg1,pkg2`
  static void Function(List<String>)? onHide;

  static Future<int> appsVersion() async => await _ch.invokeMethod<int>('appsVersion') ?? 0;

  static Future<List<App>> apps() async {
    final raw = await _ch.invokeListMethod<Map>('apps') ?? [];
    return [
      for (final m in raw)
        App(m['label'] as String, m['pkg'] as String, m['icon'] as Uint8List, (m['cat'] as int?) ?? -1),
    ];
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

  // ---------------------------------------------------- control center
  static Future<void> ccWatch(bool on) => _ch.invokeMethod('ccWatch', {'on': on});
  static Future<bool> notifAccess() async => await _ch.invokeMethod<bool>('notifAccess') ?? false;
  static Future<void> requestNotifAccess() => _ch.invokeMethod('requestNotifAccess');

  static Future<(List<Notif>, Media?, bool)> notifs() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('notifs') ?? {};
    final list = [
      for (final n in (m['list'] as List? ?? const []).cast<Map>())
        Notif(
          n['key'],
          n['pkg'],
          n['title'] ?? '',
          n['text'],
          DateTime.fromMillisecondsSinceEpoch(n['time']),
          n['clearable'] == true,
          n['icon'] as Uint8List?,
        ),
    ];
    final md = m['media'] as Map?;
    final media = md == null
        ? null
        : Media(md['title'] ?? '', md['artist'] ?? '', md['pkg'] ?? '', md['playing'] == true, md['art'] as Uint8List?);
    lastDbg = m['dbg'] as String?;
    return (list, media, m['dnd'] == true);
  }

  static Future<void> notifOpen(String key) => _ch.invokeMethod('notifOpen', {'key': key});
  static Future<void> notifDismiss(String key) => _ch.invokeMethod('notifDismiss', {'key': key});
  static Future<void> notifClear() => _ch.invokeMethod('notifClear');
  static Future<void> media(String a) => _ch.invokeMethod('media', {'a': a});
  static Future<void> dnd(bool on) => _ch.invokeMethod('dnd', {'on': on});
  static Future<bool> torch(bool on) async => await _ch.invokeMethod<bool>('torch', {'on': on}) ?? false;
  static Future<void> panel(String p) => _ch.invokeMethod('panel', {'p': p});

  static Future<(double, bool)> brightness() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('brightness') ?? {};
    return ((m['v'] as num?)?.toDouble() ?? 0.5, m['can'] == true);
  }

  static Future<bool> setBrightness(double v) async => await _ch.invokeMethod<bool>('brightness', {'v': v}) ?? false;

  static Future<String> wallsDir() async => (await _ch.invokeMethod<String>('wallsDir'))!;

  /// Downscale a huge wallpaper to just cover the screen; returns the path to use.
  static Future<String> fitWall(String path) async => await _ch.invokeMethod<String>('fitWall', {'path': path}) ?? path;
  static Future<void> sysWall(String path) => _ch.invokeMethod('sysWall', {'path': path});
  static Future<String> hash(String secret, String salt) async =>
      (await _ch.invokeMethod<String>('hash', {'secret': secret, 'salt': salt}))!;
  static Future<String?> blur(String path) => _ch.invokeMethod<String>('blur', {'path': path});

  /// Every active SIM plus the VoLTE / VoWiFi flags.
  static Future<(List<Sim>, List<String>)> cell() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('cell') ?? {};
    return (
      [for (final s in (m['sims'] as List? ?? const [])) Sim.fromMap((s as Map).cast<String, dynamic>())],
      (m['ims'] as List? ?? const []).cast<String>(),
    );
  }

  /// Accessibility-only actions: screenshot, power, lock, tile:<labels>.
  static Future<bool> sys(String a) async => await _ch.invokeMethod<bool>('sys', {'a': a}) ?? false;
  static Future<int?> nextAlarm() => _ch.invokeMethod<int>('nextAlarm');
  static Future<Map<String, bool>> states() async => (await _ch.invokeMapMethod<String, bool>('states')) ?? const {};
  static Future<bool> rotate(bool on) async => await _ch.invokeMethod<bool>('rotate', {'on': on}) ?? false;
  static Future<bool> night(bool on) async => await _ch.invokeMethod<bool>('night', {'on': on}) ?? false;
  static Future<void> ccDone() => _ch.invokeMethod('ccDone');
  static Future<bool> barOn() async => await _ch.invokeMethod<bool>('barOn') ?? false;
  static Future<void> barSettings() => _ch.invokeMethod('barSettings');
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
