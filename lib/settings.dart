import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/painting.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'native.dart';
import 'theme.dart';

enum ColorMode { wallpaper, ryoku, custom }

enum ClockStyle { inline, stacked, bubble, outline, analog, words, kanji, minimal, glass }

/// Clock colour: auto (two-tone from the palette), or one flat palette colour.
enum ClockTint { auto, light, accent, gold }

/// Date under the clock.
enum DateFmt { none, short, long, numeric, kanji }

/// Lock screen widgets, drawn top-to-bottom in the user's order.
const lockWidgetIds = ['seal', 'clock', 'date', 'battery', 'text', 'alarm', 'calendar', 'progress', 'hint'];

/// Home screen widgets (first page), each placed freely.
const homeWidgetIds = ['clock', 'date', 'battery', 'text', 'alarm', 'calendar', 'progress', 'seal'];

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
    this.lockClockY = 0.115,
    this.mark = '力',
    this.iconTint = 1.0,
    this.lock = false,
    this.lockWidgets = const ['seal', 'clock', 'date', 'battery', 'hint'],
    this.lockText = 'さらば、全ての',
    this.lockStyle = const {},
    this.lockClockStyle = ClockStyle.inline,
    this.lockDepth = true,
    this.dockLabels = false,
    this.subjectRows = const [],
    this.blur,
    this.clockTint = ClockTint.auto,
    this.clockGlow = true,
    this.widgetDepth = false,
    this.textScale = 0.9,
    this.barDay = true,
    this.barNet = true,
    this.barPct = true,
    this.barSolid = false,
    this.tapLock = true,
    this.wallX = 0,
    this.wallY = 0,
    this.wallZoom = 1,
    this.hour24 = true,
    this.dateFmt = DateFmt.none,
    this.homeWidgets = const ['clock'],
    this.homeStyle = const {},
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
  final double lockClockY; // the lock places its clock on its own
  final String mark;
  final double iconTint;
  final bool lock;
  final List<String> lockWidgets;
  final String lockText;

  /// Per lock widget look: {id: {s: size, card: bool, tint: auto|accent|light|gold}}.
  final Map<String, dynamic> lockStyle;

  /// Home widgets on the first page, and their looks and spots (same shape as [lockStyle]).
  final List<String> homeWidgets;
  final Map<String, dynamic> homeStyle;

  Map<String, dynamic> styles({bool home = false}) => home ? homeStyle : lockStyle;
  Map? _st(String id, bool home) => styles(home: home)[id] as Map?;

  double wScale(String id, {bool home = false}) => (_st(id, home)?['s'] as num?)?.toDouble() ?? 1;

  /// Width and height stretch on top of the size, from the frame's edge handles.
  /// Kept inside the same limits the handles stop at (each 0.6–2.2, height
  /// 0.6–1.7× the width), so one stretched too far before reads back sane.
  Offset wStretch(String id, {bool home = false}) {
    final sx = ((_st(id, home)?['sx'] as num?)?.toDouble() ?? 1).clamp(0.6, 2.2);
    final sy = ((_st(id, home)?['sy'] as num?)?.toDouble() ?? 1).clamp(0.6, 2.2);
    return Offset(sx, sy.clamp(sx * 0.75, sx * 1.6).clamp(0.6, 2.2));
  }

  Cfg withStretch(String id, Offset s, {bool home = false}) =>
      withStyle(id, 'sx', s.dx, home: home).withStyle(id, 'sy', s.dy, home: home);
  bool wCard(String id, {bool home = false}) => _st(id, home)?['card'] as bool? ?? true;
  String wTint(String id, {bool home = false}) => _st(id, home)?['tint'] as String? ?? 'auto';

  Cfg withStyle(String id, String k, Object v, {bool home = false}) {
    final m = {
      ...styles(home: home),
      id: {...?_st(id, home)?.cast<String, dynamic>(), k: v},
    };
    return home ? copy(homeStyle: m) : copy(lockStyle: m);
  }

  /// Free spot of a widget: centre x and top y as screen fractions. Null = it
  /// flows in line under the clock (lock only). The clock always has one.
  Offset? placeOf(String id, {bool home = false}) {
    final m = _st(id, home);
    final x = (m?['x'] as num?)?.toDouble();
    if (id == 'clock') return Offset(x ?? 0.5, home ? clockY : lockClockY);
    final y = (m?['y'] as num?)?.toDouble();
    return x == null || y == null ? null : Offset(x, y);
  }

  Cfg withPlace(String id, Offset at, {bool home = false}) {
    final c = withStyle(id, 'x', at.dx, home: home);
    if (id != 'clock') return c.withStyle(id, 'y', at.dy, home: home);
    return home ? c.copy(clockY: at.dy) : c.copy(lockClockY: at.dy);
  }

  /// Back in line under the clock (lock), forgetting the free spot.
  Cfg unplaced(String id, {bool home = false}) {
    final m = {...?_st(id, home)?.cast<String, dynamic>()}
      ..remove('x')
      ..remove('y');
    final all = {...styles(home: home), id: m};
    return home ? copy(homeStyle: all) : copy(lockStyle: all);
  }

  /// Clock stays behind the subject even when that hides part of the digits.
  bool clockAlwaysBehind({bool home = false}) => _st('clock', home)?['behind'] as bool? ?? false;

  /// Size of the clock as drawn: its own size knob times the widget scale.
  double clockSize({bool home = false}) => clockScale * wScale('clock', home: home);
  final ClockStyle lockClockStyle;
  final bool lockDepth;
  final bool dockLabels;
  final String? blur; // pre-blurred wallpaper for panel backdrops; null = bundled
  final List<double> subjectRows; // subject coverage per screen band, from the cutout
  final ClockTint clockTint;
  final bool clockGlow; // soft shadow + accent glow behind the digits
  final bool widgetDepth; // lock widgets also sit behind the subject
  final double textScale; // whole-app text size
  final bool barDay, barNet, barPct; // status bar: weekday, network cluster, battery number
  final bool tapLock; // double tap empty home space to lock
  final bool barSolid; // home status bar on a solid strip instead of a fade
  final double wallX, wallY; // crop focus, -1..1 like Alignment
  final double wallZoom; // crop zoom, 1 = just covers
  final bool hour24;
  final DateFmt dateFmt; // date line under the clock, home and lock

  /// True when the subject would hide the clock, or any one digit of it,
  /// at top [y] and height [h], centred on [x] with width [w] (all screen
  /// fractions). The grid is in wallpaper-image space, so the clock's rect is
  /// mapped through the same cover-fit, crop, zoom and overscan the wallpaper
  /// is drawn with. Then the clock is drawn in front: depth must never eat a digit.
  bool clockBuried(double y, double h, {double x = 0.5, double w = 0.7, Size screen = const Size(1, 2)}) {
    final g = subjectRows;
    if (g.length != 401) {
      if (g.isEmpty) return false;
      // older data, until migrated
      final n = g.length;
      final a = (y * n).floor().clamp(0, n - 1), b = ((y + h) * n).ceil().clamp(a + 1, n);
      final band = g.sublist(a, b);
      return band.reduce((p, q) => p + q) / band.length > 0.25;
    }
    const rows = 40, cols = 10;
    final aspect = g[400];
    final W = screen.width, H = screen.height;
    // BoxFit.cover with Alignment(wallX, wallY)
    final s0 = W / H > aspect ? W / aspect : H; // displayed image height in px
    final dh = s0, dw = s0 * aspect;
    final offX = (W - dw) * (wallX + 1) / 2, offY = (H - dh) * (wallY + 1) / 2;
    // then Transform.scale(over * zoom) about the centre
    final over = 1 + 2 * (22 * parallax + 0.025 * W + 6) / W;
    final k = over * wallZoom;
    double u(double sx) => ((W / 2 + (sx * W - W / 2) / k) - offX) / dw;
    double v(double sy) => ((H / 2 + (sy * H - H / 2) / k) - offY) / dh;
    final r0 = (v(y) * rows).floor().clamp(0, rows - 1), r1 = (v(y + h) * rows).ceil().clamp(r0 + 1, rows);
    final c0 = (u(x - w / 2) * cols).floor().clamp(0, cols - 1), c1 = (u(x + w / 2) * cols).ceil().clamp(c0 + 1, cols);
    // The subject may cover the lower part of the digits, that is the effect:
    // time stays readable as long as the top of every digit is clear. Only
    // when the upper part of a digit, or most of the clock, is hidden does
    // the clock come forward.
    final rt = r0 + ((r1 - r0) * 0.4).ceil().clamp(1, r1 - r0);
    var sum = 0.0;
    for (var c = c0; c < c1; c++) {
      var top = 0.0, all = 0.0;
      for (var r = r0; r < r1; r++) {
        final cell = g[r * cols + c];
        all += cell;
        if (r < rt) top += cell;
      }
      if (top / (rt - r0) > 0.35) return true;
      sum += all / (r1 - r0);
    }
    return sum / (c1 - c0) > 0.6;
  }

  /// Grid data predates the 40×10 format.
  bool get needsDepthGrid => subject != null && subjectRows.length != 401;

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
    double? lockClockY,
    String? mark,
    double? iconTint,
    bool? lock,
    List<String>? lockWidgets,
    String? lockText,
    Map<String, dynamic>? lockStyle,
    ClockStyle? lockClockStyle,
    bool? lockDepth,
    bool? dockLabels,
    List<double>? subjectRows,
    Object? blur = _keep,
    ClockTint? clockTint,
    bool? clockGlow,
    bool? widgetDepth,
    double? textScale,
    bool? barDay,
    bool? barNet,
    bool? barPct,
    bool? barSolid,
    bool? tapLock,
    double? wallX,
    double? wallY,
    double? wallZoom,
    bool? hour24,
    DateFmt? dateFmt,
    List<String>? homeWidgets,
    Map<String, dynamic>? homeStyle,
  }) => Cfg(
    homeWidgets: homeWidgets ?? this.homeWidgets,
    homeStyle: homeStyle ?? this.homeStyle,
    hour24: hour24 ?? this.hour24,
    dateFmt: dateFmt ?? this.dateFmt,
    wallX: wallX ?? this.wallX,
    wallY: wallY ?? this.wallY,
    wallZoom: wallZoom ?? this.wallZoom,
    textScale: textScale ?? this.textScale,
    barDay: barDay ?? this.barDay,
    barNet: barNet ?? this.barNet,
    barPct: barPct ?? this.barPct,
    barSolid: barSolid ?? this.barSolid,
    tapLock: tapLock ?? this.tapLock,
    clockTint: clockTint ?? this.clockTint,
    clockGlow: clockGlow ?? this.clockGlow,
    widgetDepth: widgetDepth ?? this.widgetDepth,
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
    lockClockY: lockClockY ?? this.lockClockY,
    mark: mark ?? this.mark,
    iconTint: iconTint ?? this.iconTint,
    lock: lock ?? this.lock,
    lockWidgets: lockWidgets ?? this.lockWidgets,
    lockText: lockText ?? this.lockText,
    lockStyle: lockStyle ?? this.lockStyle,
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
    'lockClockY': lockClockY,
    'mark': mark,
    'iconTint': iconTint,
    'lock': lock,
    'lockWidgets': lockWidgets,
    'lockText': lockText,
    'lockStyle': lockStyle,
    'lockClockStyle': lockClockStyle.name,
    'lockDepth': lockDepth,
    'dockLabels': dockLabels,
    'subjectRows': subjectRows,
    'blur': blur,
    'clockTint': clockTint.name,
    'clockGlow': clockGlow,
    'widgetDepth': widgetDepth,
    'textScale': textScale,
    'barDay': barDay,
    'barNet': barNet,
    'barPct': barPct,
    'barSolid': barSolid,
    'tapLock': tapLock,
    'wallX': wallX,
    'wallY': wallY,
    'wallZoom': wallZoom,
    'hour24': hour24,
    'dateFmt': dateFmt.name,
    'homeWidgets': homeWidgets,
    'homeStyle': homeStyle,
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
      lockClockY: (m['lockClockY'] as num?)?.toDouble() ?? (m['clockY'] as num?)?.toDouble() ?? d.lockClockY,
      mark: pick('mark', d.mark),
      iconTint: (m['iconTint'] as num?)?.toDouble() ?? d.iconTint,
      lock: pick('lock', d.lock),
      lockWidgets: (m['lockWidgets'] as List?)?.cast<String>() ?? d.lockWidgets,
      lockText: pick('lockText', d.lockText),
      lockStyle: (m['lockStyle'] as Map?)?.cast<String, dynamic>() ?? d.lockStyle,
      lockClockStyle: ClockStyle.values.asNameMap()[m['lockClockStyle']] ?? d.lockClockStyle,
      lockDepth: pick('lockDepth', d.lockDepth),
      dockLabels: pick('dockLabels', d.dockLabels),
      subjectRows: [for (final v in (m['subjectRows'] as List? ?? [])) (v as num).toDouble()],
      blur: m['blur'] as String?,
      clockTint: ClockTint.values.asNameMap()[m['clockTint']] ?? d.clockTint,
      clockGlow: pick('clockGlow', d.clockGlow),
      widgetDepth: pick('widgetDepth', d.widgetDepth),
      textScale: (m['textScale'] as num?)?.toDouble() ?? d.textScale,
      barDay: pick('barDay', d.barDay),
      barNet: pick('barNet', d.barNet),
      barPct: pick('barPct', d.barPct),
      barSolid: pick('barSolid', d.barSolid),
      tapLock: pick('tapLock', d.tapLock),
      wallX: (m['wallX'] as num?)?.toDouble() ?? 0,
      wallY: (m['wallY'] as num?)?.toDouble() ?? 0,
      wallZoom: (m['wallZoom'] as num?)?.toDouble() ?? 1,
      hour24: pick('hour24', d.hour24),
      dateFmt: DateFmt.values.asNameMap()[m['dateFmt']] ?? d.dateFmt,
      homeWidgets: (m['homeWidgets'] as List?)?.cast<String>() ?? d.homeWidgets,
      homeStyle: (m['homeStyle'] as Map?)?.cast<String, dynamic>() ?? d.homeStyle,
    );
  }
}

const _keep = Object();

/// Rough clock height in logical px, used for occlusion checks and layout.
double clockHeight(ClockStyle s, double scale, {DateFmt date = DateFmt.none}) =>
    scale *
    ((date == DateFmt.none || s == ClockStyle.minimal ? 0.0 : 40.0) +
        switch (s) {
          ClockStyle.stacked => 252.0,
          ClockStyle.inline => 90.0,
          ClockStyle.minimal => 84.0,
          ClockStyle.bubble => 270.0,
          ClockStyle.outline => 120.0,
          ClockStyle.analog => 210.0,
          ClockStyle.words => 200.0,
          ClockStyle.kanji => 230.0,
          ClockStyle.glass => 160.0,
        });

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

  /// One-time: rebuild the depth grid from the saved cutout (no ML run).
  static Future<void> migrateDepth() async {
    final c = cfg.value;
    if (!c.needsDepthGrid) return;
    final g = await Native.depthGrid(c.subject!);
    if (g != null && g.length == 401) await set(cfg.value.copy(subjectRows: g));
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

  static int _gen = 0; // newest apply wins; older ones stop at their next step

  /// Full wallpaper pipeline. The picture shows at once; palette and blurred
  /// backdrop are worked out together and land next; the depth cutout (slower,
  /// may need the ML model download) last.
  static Future<String?> applyWall(String path) async {
    final gen = ++_gen;
    PaintingBinding.instance.imageCache.clear();
    path = await Native.fitWall(path);
    if (gen != _gen) return null;
    Native.sysWall(path);
    final base = cfg.value.copy(wall: path, subject: null, subjectRows: const [], wallX: 0, wallY: 0, wallZoom: 1);
    cfg.value = base;
    final (pal, blur) = await (resolvePal(base), Native.blur(path)).wait;
    if (gen != _gen) return null;
    await set(cfg.value.copy(pal: pal, blur: blur));
    try {
      final (subject, rows) = await Native.cutDepth(path);
      if (gen != _gen) return null;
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

  static Future<List<String>?> ccTiles() async =>
      (_p ??= await SharedPreferences.getInstance()).getStringList('ccTiles');

  static Future<void> setCcTiles(List<String> v) async =>
      (_p ??= await SharedPreferences.getInstance()).setStringList('ccTiles', v);

  static Future<void> setPins(List<String> v) async =>
      (_p ??= await SharedPreferences.getInstance()).setStringList('pinned', v);
}
