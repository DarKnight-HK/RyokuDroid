import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/painting.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'native.dart';
import 'theme.dart';

enum ColorMode { wallpaper, ryoku, custom }

enum ClockStyle { stacked, inline, minimal }

/// Lock screen widgets, drawn top-to-bottom in the user's order.
const lockWidgetIds = ['seal', 'clock', 'date', 'battery', 'text', 'hint'];

/// Every knob in one immutable object, persisted as one JSON string so the
/// home engine and the lock engine always read the same thing.
@immutable
class Cfg {
  const Cfg({
    this.wall,
    this.subject,
    this.depth = true,
    this.parallax = 0.6,
    this.colorMode = ColorMode.wallpaper,
    this.seed = 0xFFFFB782,
    this.pal = Pal.ryoku,
    this.clockStyle = ClockStyle.inline,
    this.clockScale = 1.0,
    this.clockY = 0.115,
    this.mark = '力',
    this.iconTint = 1.0,
    this.lock = false,
    this.lockWidgets = const ['seal', 'clock', 'date', 'battery', 'hint'],
    this.lockText = 'さらば、全ての',
    this.lockClockStyle = ClockStyle.inline,
    this.lockDepth = true,
    this.dockLabels = false,
    this.subjectRows = const [],
    this.blur,
  });

  final String? wall; // null = bundled wallpaper
  final String? subject; // depth cutout PNG; null = bundled (only with bundled wall)
  final bool depth;
  final double parallax; // 0 = sensor off entirely
  final ColorMode colorMode;
  final int seed;
  final Pal pal; // resolved palette, cached so the lock never recomputes
  final ClockStyle clockStyle;
  final double clockScale;
  final double clockY;
  final String mark;
  final double iconTint;
  final bool lock;
  final List<String> lockWidgets;
  final String lockText;
  final ClockStyle lockClockStyle;
  final bool lockDepth;
  final bool dockLabels;
  final String? blur; // pre-blurred wallpaper for panel backdrops; null = bundled
  final List<double> subjectRows; // subject coverage per screen band, from the cutout

  /// True when the subject would hide most of a clock at [y] (fraction of height).
  bool clockBuried(double y, double h) {
    if (subjectRows.isEmpty) return false;
    final n = subjectRows.length;
    final a = (y * n).floor().clamp(0, n - 1), b = ((y + h) * n).ceil().clamp(a + 1, n);
    final band = subjectRows.sublist(a, b);
    return band.reduce((x, z) => x + z) / band.length > 0.35;
  }

  bool get bundled => wall == null;

  Cfg copy({
    Object? wall = _keep,
    Object? subject = _keep,
    bool? depth,
    double? parallax,
    ColorMode? colorMode,
    int? seed,
    Pal? pal,
    ClockStyle? clockStyle,
    double? clockScale,
    double? clockY,
    String? mark,
    double? iconTint,
    bool? lock,
    List<String>? lockWidgets,
    String? lockText,
    ClockStyle? lockClockStyle,
    bool? lockDepth,
    bool? dockLabels,
    List<double>? subjectRows,
    Object? blur = _keep,
  }) => Cfg(
    wall: wall == _keep ? this.wall : wall as String?,
    subject: subject == _keep ? this.subject : subject as String?,
    depth: depth ?? this.depth,
    parallax: parallax ?? this.parallax,
    colorMode: colorMode ?? this.colorMode,
    seed: seed ?? this.seed,
    pal: pal ?? this.pal,
    clockStyle: clockStyle ?? this.clockStyle,
    clockScale: clockScale ?? this.clockScale,
    clockY: clockY ?? this.clockY,
    mark: mark ?? this.mark,
    iconTint: iconTint ?? this.iconTint,
    lock: lock ?? this.lock,
    lockWidgets: lockWidgets ?? this.lockWidgets,
    lockText: lockText ?? this.lockText,
    lockClockStyle: lockClockStyle ?? this.lockClockStyle,
    lockDepth: lockDepth ?? this.lockDepth,
    dockLabels: dockLabels ?? this.dockLabels,
    subjectRows: subjectRows ?? this.subjectRows,
    blur: blur == _keep ? this.blur : blur as String?,
  );

  Map<String, dynamic> toJson() => {
    'wall': wall,
    'subject': subject,
    'depth': depth,
    'parallax': parallax,
    'colorMode': colorMode.name,
    'seed': seed,
    'pal': pal.toJson(),
    'clockStyle': clockStyle.name,
    'clockScale': clockScale,
    'clockY': clockY,
    'mark': mark,
    'iconTint': iconTint,
    'lock': lock,
    'lockWidgets': lockWidgets,
    'lockText': lockText,
    'lockClockStyle': lockClockStyle.name,
    'lockDepth': lockDepth,
    'dockLabels': dockLabels,
    'subjectRows': subjectRows,
    'blur': blur,
  };

  factory Cfg.fromJson(Map<String, dynamic> m) {
    const d = Cfg();
    T pick<T>(String k, T fb) => m[k] is T ? m[k] as T : fb;
    return Cfg(
      wall: m['wall'] as String?,
      subject: m['subject'] as String?,
      depth: pick('depth', d.depth),
      parallax: (m['parallax'] as num?)?.toDouble() ?? d.parallax,
      colorMode: ColorMode.values.asNameMap()[m['colorMode']] ?? d.colorMode,
      seed: pick('seed', d.seed),
      pal: m['pal'] is Map ? Pal.fromJson(m['pal']) : d.pal,
      clockStyle: ClockStyle.values.asNameMap()[m['clockStyle']] ?? d.clockStyle,
      clockScale: (m['clockScale'] as num?)?.toDouble() ?? d.clockScale,
      clockY: (m['clockY'] as num?)?.toDouble() ?? d.clockY,
      mark: pick('mark', d.mark),
      iconTint: (m['iconTint'] as num?)?.toDouble() ?? d.iconTint,
      lock: pick('lock', d.lock),
      lockWidgets: (m['lockWidgets'] as List?)?.cast<String>() ?? d.lockWidgets,
      lockText: pick('lockText', d.lockText),
      lockClockStyle: ClockStyle.values.asNameMap()[m['lockClockStyle']] ?? d.lockClockStyle,
      lockDepth: pick('lockDepth', d.lockDepth),
      dockLabels: pick('dockLabels', d.dockLabels),
      subjectRows: [for (final v in (m['subjectRows'] as List? ?? [])) (v as num).toDouble()],
      blur: m['blur'] as String?,
    );
  }
}

const _keep = Object();

/// Rough clock height in logical px, used for occlusion checks and layout.
double clockHeight(ClockStyle s, double scale) =>
    scale *
    switch (s) {
      ClockStyle.stacked => 252.0,
      ClockStyle.inline => 90.0,
      ClockStyle.minimal => 84.0,
    };

class Store {
  static final cfg = ValueNotifier<Cfg>(const Cfg());
  static SharedPreferences? _p;

  static Future<void> load() async {
    _p ??= await SharedPreferences.getInstance();
    await _p!.reload(); // other engine may have written
    final raw = _p!.getString('cfg');
    if (raw != null) {
      try {
        cfg.value = Cfg.fromJson(jsonDecode(raw));
      } catch (_) {}
    }
  }

  static Future<void> set(Cfg c, {bool recolor = false}) async {
    if (recolor) c = c.copy(pal: await resolvePal(c));
    cfg.value = c;
    _p ??= await SharedPreferences.getInstance();
    await _p!.setString('cfg', jsonEncode(c.toJson()));
  }

  /// Store a new wallpaper: palette, and a pre-blurred copy for panel backdrops.
  static Future<void> setWall(Cfg c) async {
    final blur = c.wall == null ? null : await Native.blur(c.wall!);
    await set(c.copy(blur: blur), recolor: true);
  }

  /// Full wallpaper pipeline: palette + blurred backdrop now, then the depth
  /// cutout (slower, may need the ML model download) as a second step.
  static Future<String?> applyWall(String path) async {
    PaintingBinding.instance.imageCache.clear();
    await setWall(cfg.value.copy(wall: path, subject: null, subjectRows: const []));
    try {
      final (subject, rows) = await Native.cutDepth(path);
      if (cfg.value.wall != path) return null; // user picked another meanwhile
      PaintingBinding.instance.imageCache.clear();
      await set(cfg.value.copy(subject: subject, subjectRows: rows, depth: true));
      return null;
    } catch (e) {
      return '$e';
    }
  }

  static Future<Pal> resolvePal(Cfg c) async {
    switch (c.colorMode) {
      case ColorMode.ryoku:
        return Pal.ryoku;
      case ColorMode.custom:
        return Pal.fromSeed(c.seed);
      case ColorMode.wallpaper:
        final bytes = c.wall == null
            ? (await rootBundle.load('assets/wall/wall.jpg')).buffer.asUint8List()
            : await File(c.wall!).readAsBytes();
        return Pal.fromSeed(await seedFromImage(bytes));
    }
  }

  static Future<List<String>> pins() async {
    _p ??= await SharedPreferences.getInstance();
    return _p!.getStringList('pinned') ?? [];
  }

  /// Workspaces after the main one: each a list of package names.
  static Future<List<List<String>>> workspaces() async {
    _p ??= await SharedPreferences.getInstance();
    final raw = _p!.getString('ws');
    if (raw == null) return [[]];
    try {
      return [for (final w in jsonDecode(raw) as List) (w as List).cast<String>()];
    } catch (_) {
      return [[]];
    }
  }

  static Future<void> setWorkspaces(List<List<String>> v) async =>
      (_p ??= await SharedPreferences.getInstance()).setString('ws', jsonEncode(v));

  /// Launch counts per package, for the drawer's frequent strip.
  static Future<Map<String, int>> freq() async {
    _p ??= await SharedPreferences.getInstance();
    final raw = _p!.getString('freq');
    if (raw == null) return {};
    try {
      return (jsonDecode(raw) as Map).map((k, v) => MapEntry(k as String, v as int));
    } catch (_) {
      return {};
    }
  }

  static Future<void> setFreq(Map<String, int> v) async =>
      (_p ??= await SharedPreferences.getInstance()).setString('freq', jsonEncode(v));

  static Future<List<String>> recents() async {
    _p ??= await SharedPreferences.getInstance();
    return _p!.getStringList('recent') ?? [];
  }

  static Future<void> setRecents(List<String> v) async =>
      (_p ??= await SharedPreferences.getInstance()).setStringList('recent', v);

  static Future<List<String>> hidden() async {
    _p ??= await SharedPreferences.getInstance();
    return _p!.getStringList('hidden') ?? [];
  }

  static Future<void> setHidden(List<String> v) async =>
      (_p ??= await SharedPreferences.getInstance()).setStringList('hidden', v);

  static Future<void> setPins(List<String> v) async =>
      (_p ??= await SharedPreferences.getInstance()).setStringList('pinned', v);
}
