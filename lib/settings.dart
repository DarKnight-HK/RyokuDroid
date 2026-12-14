import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;
import 'dart:ui' as ui;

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

/// App icon outline: the system's own, or one cut from the adaptive layers.
enum IconShape { system, circle, squircle, rounded, square }

/// App icon colours: as made, tinted to the palette, Android-13 themed (the
/// app's one-colour glyph on a tonal plate), or grey.
enum IconStyle { original, tinted, themed, grey }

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
    this.wallLum = const [],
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
    this.theme = UiTheme.strata,
    this.iconShape = IconShape.system,
    this.iconStyle = IconStyle.original,
    this.iconScale = 1.0,
    this.iconOverrides = const {},
    this.iconColor = 'accent',
    this.drawerGrid = false,
    this.drawerColumns = 4,
    this.drawerLabels = true,
    this.drawerTabs = true,
    this.drawerFrequent = true,
    this.drawerLetters = true,
  });

  // the app drawer's layout (Settings → App drawer)
  final bool drawerGrid; // a grid of icons, else a list with names
  final int drawerColumns; // grid: 4 or 5
  final bool drawerLabels; // grid: names under icons
  final bool drawerTabs; // category tabs (Social, Media, …)
  final bool drawerFrequent; // the frequent apps row on top
  final bool drawerLetters; // the A–Z strip

  /// The colour themed and tinted icons take: one of the wallpaper's own
  /// ('accent', 'second', 'soft') or a fixed one as '#rrggbb'.
  final String iconColor;
  Color iconInk(Pal p) => switch (iconColor) {
    'accent' => p.primary,
    'second' => p.gold,
    'soft' => Color.lerp(p.fg, p.primary, 0.35)!,
    _ => Color(int.tryParse(iconColor.replaceFirst('#', 'FF'), radix: 16) ?? p.primary.toARGB32()),
  };

  final IconShape iconShape;
  final IconStyle iconStyle;
  final double iconScale; // 0.8 … 1.25, on every app icon
  /// Per app (package): {'label': rename, 'image': path of a picked picture}.
  final Map<String, dynamic> iconOverrides;

  String? iconLabel(String pkg) => (iconOverrides[pkg] as Map?)?['label'] as String?;
  String? iconImage(String pkg) => (iconOverrides[pkg] as Map?)?['image'] as String?;

  /// Set (or with null, clear) one part of an app's override.
  Cfg withIconOverride(String pkg, String key, String? value) {
    final m = {...iconOverrides};
    final o = {...((m[pkg] as Map?) ?? const {})};
    value == null || value.isEmpty ? o.remove(key) : o[key] = value;
    o.isEmpty ? m.remove(pkg) : m[pkg] = o;
    return copy(iconOverrides: m);
  }

  /// The interface theme (Settings → Theme). See [withTheme] for what each sets.
  final UiTheme theme;
  Look get look => Look.of(theme);

  /// One tap in Settings → Theme: the interface look plus a matching set of
  /// clocks, icons and colours. The wallpaper, the widgets and where they sit
  /// are the user's and stay as they are; everything set here stays editable.
  Cfg withTheme(UiTheme t) {
    // the decorative pieces go, and the date widget too: these clocks carry the date
    List<String> clean(List<String> w) => [for (final id in w) if (id != 'seal' && id != 'hint' && id != 'date') id];
    List<String> withAll(List<String> w, List<String> add) => [...w, for (final id in add) if (!w.contains(id)) id];
    final c = switch (t) {
      // clean and current: real icons, glass clocks, nothing decorative
      UiTheme.strata => copy(
        iconTint: 0,
        iconStyle: IconStyle.original,
        iconShape: IconShape.system,
        dockLabels: false,
        colorMode: ColorMode.wallpaper,
        clockStyle: ClockStyle.glass,
        lockClockStyle: ClockStyle.glass,
        clockTint: ClockTint.auto,
        dateFmt: DateFmt.short,
        lockWidgets: clean(lockWidgets),
      ),
      // the desktop rice: mono, kanji, tinted icons, the seal and the hint
      UiTheme.ryoku => copy(
        iconTint: 1,
        iconStyle: IconStyle.tinted,
        iconShape: IconShape.system,
        dockLabels: false,
        colorMode: ColorMode.wallpaper,
        clockStyle: ClockStyle.outline,
        lockClockStyle: ClockStyle.inline,
        clockTint: ClockTint.auto,
        dateFmt: DateFmt.none,
        lockWidgets: withAll(lockWidgets.isEmpty ? ['clock'] : lockWidgets, ['seal', 'date', 'hint']),
      ),
      // quiet black and white: grey palette, monochrome icons, thin clocks
      UiTheme.mono => copy(
        iconTint: 1,
        iconStyle: IconStyle.themed,
        iconShape: IconShape.circle,
        dockLabels: false,
        colorMode: ColorMode.custom,
        seed: 0xFF8E8E8E,
        clockStyle: ClockStyle.minimal,
        lockClockStyle: ClockStyle.glass,
        clockTint: ClockTint.light,
        dateFmt: DateFmt.short,
        lockWidgets: clean(lockWidgets),
      ),
      // playful: chunky bubble digits in the accent, labelled dock
      UiTheme.pop => copy(
        iconTint: 0,
        iconStyle: IconStyle.original,
        iconShape: IconShape.squircle,
        dockLabels: true,
        colorMode: ColorMode.wallpaper,
        clockStyle: ClockStyle.bubble,
        lockClockStyle: ClockStyle.bubble,
        clockTint: ClockTint.accent,
        dateFmt: DateFmt.short,
        lockWidgets: clean(lockWidgets),
      ),
    };
    final weight = t == UiTheme.mono ? 220 : 300;
    return c.copy(theme: t).withStyle('clock', 'wght', weight).withStyle('clock', 'wght', weight, home: true);
  }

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
  final List<double> wallLum; // wallpaper brightness on the same 40×10 grid (+ aspect)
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
  /// Grid cells (rows r0..r1, cols c0..c1 of 40×10) under a screen box, given
  /// as fractions, with the wallpaper as drawn: BoxFit.cover at (wallX,
  /// wallY), then scaled by overscan × zoom about the centre.
  (int, int, int, int) _cells(double aspect, double y, double h, double x, double w, Size screen) {
    const rows = 40, cols = 10;
    final W = screen.width, H = screen.height;
    final s0 = W / H > aspect ? W / aspect : H; // displayed image height in px
    final dh = s0, dw = s0 * aspect;
    final offX = (W - dw) * (wallX + 1) / 2, offY = (H - dh) * (wallY + 1) / 2;
    final over = 1 + 2 * (22 * parallax + 0.025 * W + 6) / W;
    final k = over * wallZoom;
    double u(double sx) => ((W / 2 + (sx * W - W / 2) / k) - offX) / dw;
    double v(double sy) => ((H / 2 + (sy * H - H / 2) / k) - offY) / dh;
    final r0 = (v(y) * rows).floor().clamp(0, rows - 1), r1 = (v(y + h) * rows).ceil().clamp(r0 + 1, rows);
    final c0 = (u(x - w / 2) * cols).floor().clamp(0, cols - 1), c1 = (u(x + w / 2) * cols).ceil().clamp(c0 + 1, cols);
    return (r0, r1, c0, c1);
  }

  /// How bright the wallpaper is behind a screen box (fractions; x is the
  /// centre), 0 black … 1 white, or null when not measured yet. A bright
  /// spot counts for more than a dark one: text has to read over the
  /// brightest part it crosses, not the average.
  double? wallLumAt(double y, double h, {double x = 0.5, double w = 0.7, Size screen = const Size(1, 2)}) {
    final g = wallLum;
    if (g.length != 401) return null;
    final (r0, r1, c0, c1) = _cells(g[400], y, h, x, w, screen);
    final v = <double>[for (var r = r0; r < r1; r++) for (var c = c0; c < c1; c++) g[r * 10 + c]]..sort();
    return v[((v.length - 1) * 0.75).round()];
  }

  /// Wallpaper lightness behind a clock's digits and behind its date line
  /// (above the time for glass, under it otherwise), which can differ a lot:
  /// a date over dark space above digits over bright cloud.
  ({double? face, double? date}) clockLum(ClockStyle s, double y, double h, {double x = 0.5, double w = 0.7, Size screen = const Size(1, 2)}) {
    final band = (h * 0.16).clamp(0.015, 0.04);
    return (
      face: wallLumAt(y, h, x: x, w: w, screen: screen),
      date: wallLumAt(s == ClockStyle.glass ? y : y + h - band, band, x: x, w: w * 0.7, screen: screen),
    );
  }

  /// Does a line of the date sit under the clock's digits (where the subject
  /// may rise into it)? Glass writes it above instead.
  bool dateUnder(ClockStyle s) => s != ClockStyle.glass && (s == ClockStyle.minimal || dateFmt != DateFmt.none);

  bool clockBuried(
    double y,
    double h, {
    double x = 0.5,
    double w = 0.7,
    Size screen = const Size(1, 2),
    bool dateBelow = false,
  }) {
    final g = subjectRows;
    if (g.length != 401) {
      if (g.isEmpty) return false;
      // older data, until migrated
      final n = g.length;
      final a = (y * n).floor().clamp(0, n - 1), b = ((y + h) * n).ceil().clamp(a + 1, n);
      final band = g.sublist(a, b);
      return band.reduce((p, q) => p + q) / band.length > 0.25;
    }
    const cols = 10;
    final (r0, r1, c0, c1) = _cells(g[400], y, h, x, w, screen);
    // The subject may cover the lower part of the digits, that is the effect:
    // time stays readable as long as the top of every digit is clear. Only
    // when the upper part of a digit, or most of the clock, is hidden does
    // the clock come forward.
    final rt = r0 + ((r1 - r0) * 0.4).ceil().clamp(1, r1 - r0);
    // a date line along the bottom has no top half to spare: it must be clear
    final rb = r1 - ((r1 - r0) * 0.22).ceil().clamp(1, r1 - r0);
    var sum = 0.0;
    for (var c = c0; c < c1; c++) {
      var top = 0.0, all = 0.0, bottom = 0.0;
      for (var r = r0; r < r1; r++) {
        final cell = g[r * cols + c];
        all += cell;
        if (r < rt) top += cell;
        if (r >= rb) bottom += cell;
      }
      if (top / (rt - r0) > 0.35) return true;
      if (dateBelow && bottom / (r1 - rb) > 0.3) return true;
      sum += all / (r1 - r0);
    }
    return sum / (c1 - c0) > 0.6;
  }

  /// Grid data predates the 40×10 format.
  bool get needsDepthGrid => subject != null && subjectRows.length != 401;
  bool get needsLum => wallLum.length != 401;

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
    List<double>? wallLum,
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
    UiTheme? theme,
    IconShape? iconShape,
    IconStyle? iconStyle,
    double? iconScale,
    Map<String, dynamic>? iconOverrides,
    String? iconColor,
    bool? drawerGrid,
    int? drawerColumns,
    bool? drawerLabels,
    bool? drawerTabs,
    bool? drawerFrequent,
    bool? drawerLetters,
  }) => Cfg(
    homeWidgets: homeWidgets ?? this.homeWidgets,
    homeStyle: homeStyle ?? this.homeStyle,
    theme: theme ?? this.theme,
    iconShape: iconShape ?? this.iconShape,
    iconStyle: iconStyle ?? this.iconStyle,
    iconScale: iconScale ?? this.iconScale,
    iconOverrides: iconOverrides ?? this.iconOverrides,
    iconColor: iconColor ?? this.iconColor,
    drawerGrid: drawerGrid ?? this.drawerGrid,
    drawerColumns: drawerColumns ?? this.drawerColumns,
    drawerLabels: drawerLabels ?? this.drawerLabels,
    drawerTabs: drawerTabs ?? this.drawerTabs,
    drawerFrequent: drawerFrequent ?? this.drawerFrequent,
    drawerLetters: drawerLetters ?? this.drawerLetters,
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
    wallLum: wallLum ?? this.wallLum,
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
    'wallLum': wallLum,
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
    'theme': theme.name,
    'iconShape': iconShape.name,
    'iconStyle': iconStyle.name,
    'iconScale': iconScale,
    'iconOverrides': iconOverrides,
    'iconColor': iconColor,
    'drawerGrid': drawerGrid,
    'drawerColumns': drawerColumns,
    'drawerLabels': drawerLabels,
    'drawerTabs': drawerTabs,
    'drawerFrequent': drawerFrequent,
    'drawerLetters': drawerLetters,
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
      wallLum: [for (final v in (m['wallLum'] as List? ?? [])) (v as num).toDouble()],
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
      theme: UiTheme.values.asNameMap()[m['theme']] ?? d.theme,
      iconShape: IconShape.values.asNameMap()[m['iconShape']] ?? d.iconShape,
      // before styles existed, a tint amount above 0 meant tinted icons
      iconStyle:
          IconStyle.values.asNameMap()[m['iconStyle']] ??
          (((m['iconTint'] as num?) ?? 0) > 0 ? IconStyle.tinted : IconStyle.original),
      iconScale: (m['iconScale'] as num?)?.toDouble() ?? d.iconScale,
      iconOverrides: (m['iconOverrides'] as Map?)?.cast<String, dynamic>() ?? d.iconOverrides,
      iconColor: m['iconColor'] as String? ?? d.iconColor,
      drawerGrid: m['drawerGrid'] as bool? ?? d.drawerGrid,
      drawerColumns: (m['drawerColumns'] as num?)?.toInt() ?? d.drawerColumns,
      drawerLabels: m['drawerLabels'] as bool? ?? d.drawerLabels,
      drawerTabs: m['drawerTabs'] as bool? ?? d.drawerTabs,
      drawerFrequent: m['drawerFrequent'] as bool? ?? d.drawerFrequent,
      drawerLetters: m['drawerLetters'] as bool? ?? d.drawerLetters,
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

  /// A one-time tip: true the first [times] times it is asked for, then never.
  static Future<bool> tip(String key, {int times = 3}) async {
    _p ??= await SharedPreferences.getInstance();
    final n = _p!.getInt('tip.$key') ?? 0;
    if (n >= times) return false;
    await _p!.setInt('tip.$key', n + 1);
    return true;
  }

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

  /// Brightness of the wallpaper on the 40×10 depth grid, plus its aspect.
  static Future<List<double>> lumGrid(Uint8List bytes) async {
    final codec = await ui.instantiateImageCodec(bytes, targetWidth: 60);
    final f = await codec.getNextFrame();
    final img = f.image;
    final data = (await img.toByteData(format: ui.ImageByteFormat.rawRgba))!.buffer.asUint8List();
    final w = img.width, h = img.height, aspect = w / h;
    img.dispose();
    double lin(int c) {
      final v = c / 255;
      return v <= 0.04045 ? v / 12.92 : math.pow((v + 0.055) / 1.055, 2.4).toDouble();
    }

    final out = List<double>.filled(401, 0);
    final n = List<int>.filled(400, 0);
    for (var y = 0; y < h; y++) {
      final r = (y * 40 ~/ h).clamp(0, 39);
      for (var x = 0; x < w; x++) {
        final i = (y * w + x) * 4, c = (x * 10 ~/ w).clamp(0, 9);
        // relative luminance, then back to a perceptual 0..1 (L*)
        final l = 0.2126 * lin(data[i]) + 0.7152 * lin(data[i + 1]) + 0.0722 * lin(data[i + 2]);
        out[r * 10 + c] += l <= 0.008856 ? l * 9.033 : 1.16 * math.pow(l, 1 / 3) - 0.16;
        n[r * 10 + c]++;
      }
    }
    for (var k = 0; k < 400; k++) {
      out[k] = n[k] == 0 ? 0 : out[k] / n[k];
    }
    out[400] = aspect;
    return out;
  }

  /// Brightness grid for a wallpaper set before it was measured.
  static Future<void> migrateLum() async {
    final c = cfg.value;
    if (!c.needsLum) return;
    try {
      final bytes = c.wall == null
          ? (await rootBundle.load('assets/wall/wall.jpg')).buffer.asUint8List()
          : await File(c.wall!).readAsBytes();
      final g = await lumGrid(bytes);
      if (cfg.value.wall == c.wall) await set(cfg.value.copy(wallLum: g));
    } catch (_) {}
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
    await set(c.copy(blur: blur, wallLum: const []), recolor: true);
    await migrateLum();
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
    final base = cfg.value.copy(wall: path, subject: null, subjectRows: const [], wallLum: const [], wallX: 0, wallY: 0, wallZoom: 1);
    cfg.value = base;
    final (pal, blur, lum) = await (resolvePal(base), Native.blur(path), lumGrid(File(path).readAsBytesSync())).wait;
    if (gen != _gen) return null;
    await set(cfg.value.copy(pal: pal, blur: blur, wallLum: lum));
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
