import 'dart:math' as math;
import 'dart:ui' show Rect;

import 'package:flutter/services.dart';

class App {
  App(this.sysLabel, this.pkg, this.icon, this.cat, {this.full, this.mono}) : label = sysLabel;
  final String sysLabel; // the app's own name
  String label; // what Strata shows: the user's rename, else [sysLabel]
  final String pkg;
  final Uint8List icon; // drawn in the system's icon shape
  final Uint8List? full; // adaptive icons: the layers unmasked, to cut any shape from
  final Uint8List? mono; // Android 13+ themed-icon glyph, when the app has one
  final int cat; // ApplicationInfo.category, -1 when the app doesn't declare one
}

class NotifAction {
  const NotifAction(this.title, this.reply);
  final String title;
  final bool reply; // has a free-form text field (inline reply)
}

class Notif {
  Notif.fromMap(Map m)
    : key = m['key'],
      pkg = m['pkg'],
      app = m['app'] ?? m['pkg'],
      title = m['title'] ?? '',
      text = m['text'],
      sub = m['sub'],
      time = DateTime.fromMillisecondsSinceEpoch(m['time']),
      clearable = m['clearable'] == true,
      ongoing = m['ongoing'] == true,
      silent = m['silent'] == true,
      color = (m['color'] as int?) ?? 0,
      icon = m['icon'] as Uint8List?,
      large = m['large'] as Uint8List?,
      picture = m['picture'] as Uint8List?,
      progress = (m['progress'] as List?)?.cast<int>(),
      msgs = [for (final x in (m['msgs'] as List? ?? const [])) ((x as List)[0] as String, x[1] as String)],
      actions = [
        for (final x in (m['actions'] as List? ?? const []).cast<Map>()) NotifAction(x['title'] ?? '', x['reply'] == true),
      ];
  final String key, pkg, app, title;
  final String? text, sub;
  final DateTime time;
  final bool clearable, ongoing, silent;
  final int color; // the app's accent, 0 = none
  final Uint8List? icon, large, picture;
  final List<int>? progress; // [value, max, indeterminate]
  final List<(String, String)> msgs; // conversation: (sender, text)
  final List<NotifAction> actions;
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

  /// System setting: notification content may show on the lock screen.
  static bool showPrivate = true;

  /// Native → Dart events: 'home' (home key on home), 'shown' (lock visible).
  static void on(String event, VoidCallback cb) {
    _handlers[event] = cb;
    _listen();
  }

  /// Same, for events that carry a value (drag deltas, flags).
  static void onArg(String event, void Function(dynamic) cb) {
    _argHandlers[event] = cb;
    _listen();
  }

  static final _argHandlers = <String, void Function(dynamic)>{};

  static void _listen() => _ch.setMethodCallHandler((call) async {
    if (call.method == 'hide') return onHide?.call((call.arguments as List).cast<String>());
    final a = _argHandlers[call.method];
    if (a != null) return a(call.arguments);
    _handlers[call.method]?.call();
  });

  /// adb setup: `am start -n dev.hex.ryoku_mobile/.MainActivity --esa hide pkg1,pkg2`
  static void Function(List<String>)? onHide;

  static Future<int> appsVersion() async => await _ch.invokeMethod<int>('appsVersion') ?? 0;

  static Future<List<App>> apps() async {
    final raw = await _ch.invokeListMethod<Map>('apps') ?? [];
    return [
      for (final m in raw)
        App(
          m['label'] as String,
          m['pkg'] as String,
          m['icon'] as Uint8List,
          (m['cat'] as int?) ?? -1,
          full: m['full'] as Uint8List?,
          mono: m['mono'] as Uint8List?,
        ),
    ];
  }

  /// Last finger-down point anywhere in the app (logical px), set by Shell.
  static Offset? lastTouch;

  /// Opens like the stock launcher: the app grows out of where it was tapped.
  static Future<void> launch(String pkg) {
    final t = lastTouch;
    return _ch.invokeMethod('launch', {
      'pkg': pkg,
      if (t != null) 'rect': [t.dx - 28, t.dy - 28, 56.0, 56.0],
    });
  }
  static Future<void> info(String pkg) => _ch.invokeMethod('info', {'pkg': pkg});
  static Future<void> shade() => _ch.invokeMethod('shade');
  /// Tapped on the lock: ask for unlock, then open that notification.
  static Future<void> unlockOpen(String key) => _ch.invokeMethod('unlockOpen', {'key': key});
  static Future<void> unlock() => _ch.invokeMethod('unlock');
  static Future<String?> pickImage(String name) => _ch.invokeMethod<String>('pickImage', {'name': name});
  static Future<bool> setLock(bool on) async => await _ch.invokeMethod<bool>('setLock', {'on': on}) ?? false;
  static Future<bool> overlayOk() async => await _ch.invokeMethod<bool>('overlayOk') ?? false;
  static Future<void> requestOverlay() => _ch.invokeMethod('requestOverlay');

  /// 40×10 subject coverage grid of an existing cutout png.
  static Future<List<double>?> depthGrid(String path) async =>
      (await _ch.invokeListMethod<num>('depthGrid', {'path': path}))?.map((v) => v.toDouble()).toList();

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
    final list = [for (final n in (m['list'] as List? ?? const []).cast<Map>()) Notif.fromMap(n)];
    final md = m['media'] as Map?;
    final media = md == null
        ? null
        : Media(md['title'] ?? '', md['artist'] ?? '', md['pkg'] ?? '', md['playing'] == true, md['art'] as Uint8List?);
    lastDbg = m['dbg'] as String?;
    showPrivate = m['priv'] != false;
    return (list, media, m['dnd'] == true);
  }

  static Future<void> notifOpen(String key) => _ch.invokeMethod('notifOpen', {'key': key});
  static Future<bool> notifAction(String key, int i, {String? reply}) async =>
      await _ch.invokeMethod<bool>('notifAction', {'key': key, 'i': i, 'reply': reply}) ?? false;
  static Future<void> notifSnooze(String key, int minutes) => _ch.invokeMethod('notifSnooze', {'key': key, 'min': minutes});
  /// The CC overlay takes focus only while typing a reply.
  static Future<void> ccFocus(bool on) => _ch.invokeMethod('ccFocus', {'on': on});
  static Future<void> notifSettings(String pkg) => _ch.invokeMethod('notifSettings', {'pkg': pkg});
  static Future<void> notifDismiss(String key) => _ch.invokeMethod('notifDismiss', {'key': key});
  static Future<void> notifClear() => _ch.invokeMethod('notifClear');
  static Future<void> media(String a) => _ch.invokeMethod('media', {'a': a});
  static Future<void> dnd(bool on) => _ch.invokeMethod('dnd', {'on': on});
  static Future<bool> torch(bool on) async => await _ch.invokeMethod<bool>('torch', {'on': on}) ?? false;
  static Future<void> panel(String p) => _ch.invokeMethod('panel', {'p': p});

  /// Brightness as the stock slider shows it: perceptual (gamma 2.2), not
  /// the raw 0–255 level, so the middle of the track looks like the middle.
  static Future<({double v, bool can, bool auto})> brightness() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('brightness') ?? {};
    final raw = (m['v'] as num?)?.toDouble() ?? 0.5;
    return (v: math.pow(raw.clamp(0.0, 1.0), 1 / 2.2).toDouble(), can: m['can'] == true, auto: m['auto'] == true);
  }

  static Future<bool> setBrightness(double v) async =>
      await _ch.invokeMethod<bool>('brightness', {'v': math.pow(v.clamp(0.0, 1.0), 2.2).toDouble()}) ?? false;

  static Future<bool> setAutoBrightness(bool on) async =>
      await _ch.invokeMethod<bool>('brightness', {'auto': on}) ?? false;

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
  static Future<bool> lockReady() async {
    try {
      return await _ch.invokeMethod<bool>('lockReady') ?? false;
    } catch (_) {
      return false;
    }
  }

  static Future<void> ccSnap(bool on) => _ch.invokeMethod('ccSnap', {'on': on});
  static Future<int?> nextAlarm() => _ch.invokeMethod<int>('nextAlarm');
  static Future<Map<String, bool>> states() async => (await _ch.invokeMapMethod<String, bool>('states')) ?? const {};
  static Future<bool> rotate(bool on) async => await _ch.invokeMethod<bool>('rotate', {'on': on}) ?? false;
  static Future<bool> night(bool on) async => await _ch.invokeMethod<bool>('night', {'on': on}) ?? false;
  static Future<void> ccDone() => _ch.invokeMethod('ccDone');
  static Future<bool> barOn() async => await _ch.invokeMethod<bool>('barOn') ?? false;
  static Future<void> barSettings() => _ch.invokeMethod('barSettings');
  static Future<void> previewLock() => _ch.invokeMethod('previewLock');

  /// What first-run setup has granted so far: home, overlay, notif, bar, phone, write, secure.
  static Future<Map<String, bool>> setup() async => (await _ch.invokeMapMethod<String, bool>('setup')) ?? const {};
  static Future<void> requestHome() => _ch.invokeMethod('requestHome');
  static Future<void> requestPhone() => _ch.invokeMethod('requestPhone');
  static Future<void> requestWrite() => _ch.invokeMethod('requestWrite');

  /// Screen areas (logical px, l/t/r/b) where the system back swipe stays off.
  static Future<void> gestureExclude(List<Rect> rects) => _ch
      .invokeMethod('gestureExclude', {
        'rects': [for (final r in rects) [r.left, r.top, r.right, r.bottom]],
      })
      .catchError((_) {});

  static Future<(String, int)> net() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('net');
    return ((m?['kind'] as String?) ?? 'none', (m?['level'] as int?) ?? 0);
  }

  static Future<(int, bool)> battery() async {
    final m = await _ch.invokeMapMethod<String, dynamic>('battery');
    return ((m?['level'] as int?) ?? 0, (m?['charging'] as bool?) ?? false);
  }
}
