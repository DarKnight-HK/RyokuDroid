import 'dart:math';
import 'dart:async';
import 'dart:io';
import 'dart:typed_data';
import 'dart:ui' show DisplayFeatureType;

import 'package:flutter/material.dart';
import 'package:flutter/physics.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/scheduler.dart';
import 'package:sensors_plus/sensors_plus.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';

// ------------------------------------------------------------------ layout

/// Top inset with the status bar hidden: just clear the camera punch-hole,
/// not the whole (invisible) status bar height.
/// The camera punch-hole, if the display reports one at the top.
Rect? topCutout(BuildContext context) {
  for (final f in MediaQuery.displayFeaturesOf(context)) {
    if (f.type == DisplayFeatureType.cutout && f.bounds.top < 5) return f.bounds;
  }
  return null;
}

double safeTop(BuildContext context) {
  var bottom = 0.0;
  for (final f in MediaQuery.displayFeaturesOf(context)) {
    if (f.type == DisplayFeatureType.cutout && f.bounds.top < 5) {
      bottom = bottom > f.bounds.bottom ? bottom : f.bounds.bottom;
    }
  }
  return bottom + 6;
}

// ------------------------------------------------------------------ surfaces

/// Ryoku card: dim translucent fill, hairline border, and the sumi edge
/// (1px lit line along the top, inset by the radius).
class Panel extends StatelessWidget {
  const Panel({super.key, required this.child, this.padding, this.alpha = 0.62});
  final Widget child;
  final EdgeInsets? padding;
  final double alpha;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return DecoratedBox(
      decoration: BoxDecoration(
        color: p.bg.withValues(alpha: alpha),
        borderRadius: BorderRadius.circular(R.radius),
        border: Border.all(color: p.muted.withValues(alpha: 0.22)),
      ),
      child: Stack(
        children: [
          Padding(padding: padding ?? const EdgeInsets.all(12), child: child),
          Positioned(
            top: 0,
            left: R.radius,
            right: R.radius,
            child: ColoredBox(color: p.fg.withValues(alpha: 0.10), child: const SizedBox(height: 1)),
          ),
        ],
      ),
    );
  }
}

/// Section eyebrow: tick, seal, tracked mono label.
class Eyebrow extends StatelessWidget {
  const Eyebrow(this.label, {super.key, this.s = 1, this.mark = true});
  final String label;
  final double s;
  final bool mark;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        ColoredBox(
          color: p.primary,
          child: SizedBox(width: 20 * s, height: 1.5 * s),
        ),
        SizedBox(width: 9 * s),
        if (mark) ...[Seal(size: 13 * s), SizedBox(width: 9 * s)],
        Text(label.toUpperCase(), style: R.eyebrow(p.muted, s)),
      ],
    );
  }
}

class Seal extends StatelessWidget {
  const Seal({super.key, this.size = 13, this.color});
  final double size;
  final Color? color;
  @override
  Widget build(BuildContext context) => ValueListenableBuilder(
    valueListenable: Store.cfg,
    builder: (_, c, _) => Text(
      c.mark,
      style: R
          .jp(size, color: (color ?? Pal.of(context).primary).withValues(alpha: 0.9))
          .copyWith(fontFamilyFallback: const ['sans-serif']),
    ),
  );
}

/// App icon washed into the palette: luminance mapped onto bg → primary → fg,
/// so stock icons sit inside the rice. strength 0 = original colours.
class Tinted extends StatelessWidget {
  const Tinted({super.key, required this.icon, this.size = 40});
  final Uint8List icon;
  final double size;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final s = Store.cfg.value.iconTint;
    final img = Image.memory(
      icon,
      width: size,
      height: size,
      cacheWidth: (size * 3).round(), // decode small, never at 144 for 28px rows
      gaplessPlayback: true,
      filterQuality: FilterQuality.medium,
    );
    if (s <= 0) return img;
    // grayscale luminance weights, scaled into the primary hue, plus a lift
    // toward fg so whites stay paper-coloured.
    double ch(Color c, int i) => (i == 0
        ? c.r
        : i == 1
        ? c.g
        : c.b);
    List<double> row(int i) {
      final k = ch(p.primary, i) * 0.85 + ch(p.fg, i) * 0.25;
      final keep = [0.0, 0.0, 0.0]..[i] = 1.0;
      return [
        keep[0] * (1 - s) + 0.2126 * k * s,
        keep[1] * (1 - s) + 0.7152 * k * s,
        keep[2] * (1 - s) + 0.0722 * k * s,
        0,
        ch(p.bg, i) * 255 * 0.15 * s,
      ];
    }

    return ColorFiltered(colorFilter: ColorFilter.matrix([...row(0), ...row(1), ...row(2), 0, 0, 0, 1, 0]), child: img);
  }
}

// ------------------------------------------------------------------ clock

/// One timer for the whole app, firing on the minute boundary only.
class Clock {
  static final now = ValueNotifier(DateTime.now());
  static Timer? _t;
  static void start() {
    _t?.cancel();
    now.value = DateTime.now();
    final n = now.value;
    _t = Timer(Duration(seconds: 60 - n.second, milliseconds: -n.millisecond + 5), start);
  }

  static void stop() => _t?.cancel();
}

const weekdayJp = ['月', '火', '水', '木', '金', '土', '日'];
const weekdayEn = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const monthsEn = ['JAN', 'FEB', 'MAR', 'APR', 'MAY', 'JUN', 'JUL', 'AUG', 'SEP', 'OCT', 'NOV', 'DEC'];

const _monthsLong = [
  'january', 'february', 'march', 'april', 'may', 'june', //
  'july', 'august', 'september', 'october', 'november', 'december',
];
const _daysLong = ['monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday', 'sunday'];

/// The date line in the chosen format.
String formatDate(DateTime n, DateFmt f) => switch (f) {
  DateFmt.none || DateFmt.short => dateLine(n),
  DateFmt.long => '${_daysLong[n.weekday - 1]}, ${n.day} ${_monthsLong[n.month - 1]}',
  DateFmt.numeric => '${n.day.toString().padLeft(2, '0')}.${n.month.toString().padLeft(2, '0')}.${n.year}',
  DateFmt.kanji => '${n.month}月${n.day}日 ${weekdayJp[n.weekday - 1]}曜日',
};

String dateLine(DateTime n) =>
    '${weekdayEn[n.weekday - 1]} · ${n.day.toString().padLeft(2, '0')} ${monthsEn[n.month - 1]}';

class BigClock extends StatelessWidget {
  const BigClock({super.key, required this.style, this.scale = 1});
  final ClockStyle style;
  final double scale;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    // every style centred and shrunk to fit: big sizes never spill off-screen
    return ValueListenableBuilder(
      valueListenable: Clock.now,
      builder: (_, n, _) {
        final f = Store.cfg.value.dateFmt;
        final face = _face(p, n);
        // shrink-wraps the face, so a small clock only takes its own space
        return Align(
          widthFactor: 1,
          heightFactor: 1,
          child: FittedBox(
            fit: BoxFit.scaleDown,
            child: f == DateFmt.none || style == ClockStyle.minimal
                ? face
                : Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      face,
                      SizedBox(height: 8 * scale),
                      Text(
                        formatDate(n, f),
                        style: (f == DateFmt.kanji ? R.jp(18 * scale, color: p.fg) : R.eyebrow(p.fg, 1.3 * scale))
                            .copyWith(shadows: [Shadow(color: p.bg.withValues(alpha: 0.7), blurRadius: 10)]),
                      ),
                    ],
                  ),
          ),
        );
      },
    );
  }

  Widget _face(Pal p, DateTime n) {
    {
      {
        // 12h hours carry no leading zero (7:20, not 07:20), like every native clock;
        // the stacked style keeps two digits so its block stays square
        final h = Store.cfg.value.hour24 ? n.hour : (n.hour % 12 == 0 ? 12 : n.hour % 12);
        final hh = Store.cfg.value.hour24 || style == ClockStyle.stacked ? h.toString().padLeft(2, '0') : '$h';
        final mm = n.minute.toString().padLeft(2, '0');
        final wd = weekdayJp[n.weekday - 1];
        final cfg = Store.cfg.value;
        final glow = cfg.clockGlow
            ? [
                Shadow(
                  color: p.bg.withValues(alpha: 0.55),
                  blurRadius: 18,
                  offset: const Offset(0, 2),
                ), // legible on bright walls
                Shadow(color: p.primary.withValues(alpha: 0.35), blurRadius: 28),
              ]
            : const <Shadow>[];
        // main and accent colours; a flat tint paints both the same
        final (main, accent) = switch (cfg.clockTint) {
          ClockTint.auto => (p.fg, p.primary),
          ClockTint.light => (p.fg, p.fg),
          ClockTint.accent => (p.primary, p.primary),
          ClockTint.gold => (p.gold, p.gold),
        };
        TextStyle big(Color c, double sz) => R
            .mono(sz * scale, color: c, w: FontWeight.w700, track: -sz * scale / 22)
            .copyWith(height: 0.95, shadows: glow);
        switch (style) {
          case ClockStyle.stacked:
            return Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(hh, style: big(main, 132)),
                    Padding(
                      padding: EdgeInsets.only(top: 14 * scale, left: 6 * scale),
                      child: Text('$wd\n曜', style: R.jp(30 * scale, color: p.primary).copyWith(height: 1.1)),
                    ),
                  ],
                ),
                Text(mm, style: big(accent, 132)),
              ],
            );
          case ClockStyle.inline:
            return Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Text(hh, style: big(main, 92)),
                Text(':', style: big(accent, 92)),
                Text(mm, style: big(main, 92)),
              ],
            );
          case ClockStyle.bubble:
            // heavy flat digits that just touch side by side; the minutes row
            // tucks up into the hours and throws a soft shadow onto them
            final fill = Color.lerp(main, accent, 0.25)!;
            final sz = 170 * scale;
            return SizedBox(
              height: sz * 1.56,
              child: Stack(
                clipBehavior: Clip.none,
                alignment: Alignment.topCenter,
                children: [
                  _Bubbles(hh, sz, fill, p.bg),
                  Positioned(top: sz * 0.7, child: _Bubbles(mm, sz, fill, p.bg)),
                ],
              ),
            );
          case ClockStyle.outline:
            final stroke = Paint()
              ..style = PaintingStyle.stroke
              ..strokeWidth = 2.4 * scale
              ..color = main;
            return Text(
              '$hh:$mm',
              style: TextStyle(
                fontFamily: 'Bubble',
                fontSize: 100 * scale,
                height: 1,
                letterSpacing: 5 * scale, // outlines must not run into each other or the colon
                foreground: stroke,
              ),
            );
          case ClockStyle.analog:
            return SizedBox.square(
              dimension: 200 * scale,
              child: CustomPaint(painter: _Dial(n, main, accent, p.muted, cfg.clockGlow ? p.bg : null)),
            );
          case ClockStyle.words:
            final (a, b) = _words(n);
            return Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  a,
                  textAlign: TextAlign.center,
                  style: R.mono(30 * scale, color: accent, w: FontWeight.w700).copyWith(shadows: glow, height: 1.1),
                ),
                Text(
                  b,
                  textAlign: TextAlign.center,
                  style: R
                      .mono(54 * scale, color: main, w: FontWeight.w700, track: -1)
                      .copyWith(shadows: glow, height: 1.05),
                ),
              ],
            );
          case ClockStyle.kanji:
            return Row(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  _kanji(n.hour) + '時',
                  style: R.jp(64 * scale, color: main).copyWith(shadows: glow, height: 1.05),
                ),
                SizedBox(width: 10 * scale),
                Padding(
                  padding: EdgeInsets.only(top: 90 * scale),
                  child: Text(
                    '${_kanji(n.minute)}分',
                    style: R.jp(40 * scale, color: accent).copyWith(shadows: glow),
                  ),
                ),
              ],
            );
          case ClockStyle.minimal:
            return Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  '$hh:$mm',
                  style: R.mono(56 * scale, color: p.fg, w: FontWeight.w400, track: 6 * scale),
                ),
                const SizedBox(height: 6),
                Eyebrow(
                  formatDate(n, Store.cfg.value.dateFmt == DateFmt.none ? DateFmt.short : Store.cfg.value.dateFmt),
                  s: scale,
                ),
              ],
            );
        }
      }
    }
  }
}

const _ones = ['〇', '一', '二', '三', '四', '五', '六', '七', '八', '九'];

/// 0..59 in kanji numerals, written top to bottom (23 → 二十三).
String _kanji(int v) {
  final t = v ~/ 10, o = v % 10;
  final tens = t == 0 ? '' : (t == 1 ? '十' : '${_ones[t]}十');
  final s = tens + (o == 0 && t > 0 ? '' : _ones[o]);
  return s.split('').join('\n');
}

const _num = [
  'twelve', 'one', 'two', 'three', 'four', 'five', 'six', 'seven', 'eight', 'nine', 'ten', 'eleven', //
];

/// "quarter past" / "ten" style: the phrase, then the hour word.
(String, String) _words(DateTime n) {
  final m = (n.minute / 5).round() * 5 % 60;
  final h = (n.hour + (n.minute >= 33 ? 1 : 0)) % 12;
  final phrase = switch (m) {
    0 => "o'clock",
    15 => 'quarter past',
    30 => 'half past',
    45 => 'quarter to',
    < 30 => '${_minWord(m)} past',
    _ => '${_minWord(60 - m)} to',
  };
  return m == 0 ? ('it is', '${_num[h]}\n$phrase') : (phrase, _num[h]);
}

String _minWord(int m) => switch (m) {
  5 => 'five',
  10 => 'ten',
  20 => 'twenty',
  25 => 'twenty-five',
  _ => '$m',
};

class _Bubbles extends StatelessWidget {
  const _Bubbles(this.digits, this.size, this.fill, this.shade);
  final String digits;
  final double size;
  final Color fill;
  final Color? shade; // set on the front row: its shadow falls on the row behind

  @override
  Widget build(BuildContext context) {
    final st = TextStyle(
      fontFamily: 'Bubble',
      fontSize: size,
      height: 1,
      color: fill,
      shadows: shade == null
          ? null
          : [
              Shadow(
                color: shade!.withValues(alpha: 0.5),
                blurRadius: size * 0.05,
                offset: Offset(-size * 0.012, -size * 0.012),
              ),
            ],
    );
    // pack by each glyph's real advance, pulled in slightly so they kiss
    final kiss = size * 0.09;
    final ws = [
      for (final d in digits.split(''))
        (TextPainter(
          text: TextSpan(text: d, style: st),
          textDirection: TextDirection.ltr,
        )..layout()).width,
    ];
    var x = 0.0;
    final xs = <double>[];
    for (final w in ws) {
      xs.add(x);
      x += w - kiss;
    }
    return SizedBox(
      width: x + kiss,
      height: size,
      child: Stack(
        clipBehavior: Clip.none,
        children: [
          for (var k = 0; k < digits.length; k++)
            Positioned(
              left: xs[k],
              top: 0,
              child: Text(digits[k], style: st),
            ),
        ],
      ),
    );
  }
}

class _Dial extends CustomPainter {
  _Dial(this.n, this.main, this.accent, this.muted, this.shade);
  final DateTime n;
  final Color main, accent, muted;
  final Color? shade;

  @override
  void paint(Canvas c, Size s) {
    final o = s.center(Offset.zero), r = s.width / 2;
    if (shade != null) c.drawCircle(o, r, Paint()..color = shade!.withValues(alpha: 0.35));
    final tick = Paint()..strokeCap = StrokeCap.round;
    for (var i = 0; i < 12; i++) {
      final a = i * pi / 6;
      final major = i % 3 == 0;
      tick
        ..color = major ? accent : muted
        ..strokeWidth = major ? 4 : 2;
      final d = Offset(sin(a), -cos(a));
      c.drawLine(o + d * (r - (major ? 18 : 10)), o + d * (r - 4), tick);
    }
    void hand(double a, double len, double w, Color col) => c.drawLine(
      o,
      o + Offset(sin(a), -cos(a)) * len,
      Paint()
        ..color = col
        ..strokeWidth = w
        ..strokeCap = StrokeCap.round,
    );
    hand((n.hour % 12 + n.minute / 60) * pi / 6, r * 0.5, 9, main);
    hand(n.minute * pi / 30, r * 0.78, 5, accent);
    c.drawCircle(o, 6, Paint()..color = accent);
  }

  @override
  bool shouldRepaint(_Dial o) => o.n.minute != n.minute || o.main != main || o.accent != accent;
}

class BatteryMeter extends StatelessWidget {
  const BatteryMeter({super.key, required this.level, required this.charging});
  final int level;
  final bool charging;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final c = level <= 15 && !charging ? p.urgent : (charging ? p.gold : p.fg);
    final lit = (level / 10).ceil();
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(charging ? '󱐋' : '󰁹', style: R.mono(12, color: c)),
        const SizedBox(width: 6),
        for (var i = 0; i < 10; i++)
          Padding(
            padding: const EdgeInsets.only(right: 1.5),
            child: ColoredBox(
              color: i < lit ? c : p.muted.withValues(alpha: 0.25),
              child: const SizedBox(width: 3, height: 9),
            ),
          ),
        const SizedBox(width: 5),
        Text(
          '$level%',
          style: R.mono(10, color: c, w: FontWeight.w700, track: 1),
        ),
      ],
    );
  }
}

/// Network glyph + 4 signal bars, drawn in palette instead of the system's.
/// Status-bar network cluster: VoLTE/VoWiFi tags, each SIM's bars (with the
/// data SIM's type when off wifi) and wifi.
class CellMeter extends StatelessWidget {
  const CellMeter({super.key, required this.sims, required this.ims, required this.wifi});
  final List<Sim> sims;
  final List<String> ims;
  final bool wifi;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        for (final t in ims)
          Container(
            margin: const EdgeInsets.only(right: 6),
            padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 1),
            decoration: BoxDecoration(
              border: Border.all(color: p.muted.withValues(alpha: 0.7)),
              borderRadius: BorderRadius.circular(2),
            ),
            child: Text(
              t,
              style: R.mono(7.5, color: p.muted, w: FontWeight.w700),
            ),
          ),
        for (final s in sims) ...[
          if (s.data && !wifi && s.type.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(right: 3, bottom: 4),
              child: Text(
                s.type,
                style: R.mono(8.5, color: p.fg, w: FontWeight.w700),
              ),
            ),
          for (var i = 0; i < 4; i++)
            Padding(
              padding: const EdgeInsets.only(right: 1.5),
              child: ColoredBox(
                color: i < s.level ? p.fg : p.muted.withValues(alpha: 0.3),
                child: SizedBox(width: 2.5, height: 4.0 + i * 2),
              ),
            ),
          const SizedBox(width: 5),
        ],
        if (wifi) Text('󰖩', style: R.mono(12, color: p.fg)),
        if (!wifi && sims.isEmpty) Text('󰖪', style: R.mono(12, color: p.urgent)),
      ],
    );
  }
}

class NetMeter extends StatelessWidget {
  const NetMeter({super.key, required this.kind, required this.level});
  final String kind;
  final int level;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final glyph = switch (kind) {
      'wifi' => '󰖩',
      'cell' => '󰒢',
      'none' => '󰖪',
      _ => '󰈀',
    };
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(glyph, style: R.mono(12, color: kind == 'none' ? p.urgent : p.fg)),
        if (kind == 'cell') ...[
          const SizedBox(width: 4),
          for (var i = 0; i < 4; i++)
            Padding(
              padding: const EdgeInsets.only(right: 1.5),
              child: ColoredBox(
                color: i < level ? p.fg : p.muted.withValues(alpha: 0.25),
                child: SizedBox(width: 2.5, height: 4.0 + i * 2),
              ),
            ),
        ],
      ],
    );
  }
}

// ------------------------------------------------------------------ depth

/// Accelerometer parallax. Low-rate sensor (~15 Hz), smoothed by a ticker
/// that only runs while the value is still moving, and fully detached when
/// strength is 0 or the screen is not visible.
class Parallax {
  static final tilt = ValueNotifier(Offset.zero);
  static Offset _target = Offset.zero;
  static StreamSubscription? _sub;
  static Ticker? _ticker;

  static void start() {
    if (Store.cfg.value.parallax <= 0) return stop();
    _ticker ??= Ticker(_step);
    _sub ??= accelerometerEventStream(samplingPeriod: SensorInterval.normalInterval).listen((e) {
      final t = Offset((-e.x / 4).clamp(-1.0, 1.0), ((e.y - 6) / 4).clamp(-1.0, 1.0));
      if ((t - _target).distance > 0.05) {
        // dead zone: a phone on a desk must not render
        _target = t;
        if (!_ticker!.isActive) _ticker!.start();
      }
    });
  }

  static void _step(Duration _) {
    final cur = tilt.value;
    final next = Offset.lerp(cur, _target, 0.10)!;
    tilt.value = next;
    if ((next - _target).distance < 0.004) _ticker!.stop();
  }

  static void stop() {
    _sub?.cancel();
    _sub = null;
    _ticker?.stop();
  }
}

ImageProvider wallImage(Cfg c, {int? w}) {
  final base = c.wall == null ? const AssetImage('assets/wall/wall.jpg') as ImageProvider : FileImage(File(c.wall!));
  return w == null ? base : ResizeImage(base, width: w, policy: ResizeImagePolicy.fit);
}

ImageProvider? subjectImage(Cfg c, {int? w}) {
  ImageProvider? base;
  if (c.subject != null && File(c.subject!).existsSync()) {
    // any wallpaper, cut on device
    base = FileImage(File(c.subject!));
  } else if (c.bundled) {
    base = const AssetImage('assets/wall/subject.png');
  }
  if (base == null) return null;
  return w == null ? base : ResizeImage(base, width: w, policy: ResizeImagePolicy.fit);
}

/// wallpaper → [middle] → subject cutout, with parallax between them.
/// `veil` 0..1 crossfades to a pre-blurred copy (a 1/8 decode, upscaled):
/// it looks like a blur but costs one tiny texture instead of a live filter.
class DepthScene extends StatelessWidget {
  const DepthScene({
    super.key,
    required this.cfg,
    this.middle,
    this.veil,
    this.depth = true,
    this.middleInFront = false,
  });
  final Cfg cfg;
  final Widget? middle;
  final Animation<double>? veil;
  final bool depth;
  final bool middleInFront; // subject would bury the clock: draw it on top instead

  @override
  Widget build(BuildContext context) {
    final mq = MediaQuery.of(context);
    final pxW = (mq.size.width * mq.devicePixelRatio).round();
    final strength = cfg.parallax;
    // full-res: the cutout sits on top of the wall, any softness shows
    final subj = depth && cfg.depth ? subjectImage(cfg, w: pxW) : null;

    // wall, cutout and blur share one crop, so they always line up
    Widget img(ImageProvider p, {FilterQuality q = FilterQuality.low}) => Image(
      image: p,
      fit: BoxFit.cover,
      alignment: Alignment(cfg.wallX, cfg.wallY),
      width: mq.size.width,
      height: mq.size.height,
      gaplessPlayback: true,
      filterQuality: q,
    );

    Widget moving(Widget child, double k) => strength <= 0
        ? child
        : ValueListenableBuilder(
            valueListenable: Parallax.tilt,
            child: child,
            builder: (_, t, ch) =>
                Transform.translate(offset: Offset(t.dx * k * strength, t.dy * k * 0.7 * strength), child: ch),
          );

    // overscan sized from the worst case: tilt (22px × strength) plus the
    // workspace drift (2.5% of width), with a little slack
    final over = 1 + 2 * (22 * strength + 0.025 * mq.size.width + 6) / mq.size.width;
    // no RepaintBoundary here: an image is one textured quad, caching it would
    // only allocate another full-screen texture.
    Widget layer(Widget w) => Positioned.fill(
      child: Transform.scale(scale: over * cfg.wallZoom, child: w),
    );

    return Stack(
      fit: StackFit.expand,
      children: [
        ColoredBox(color: cfg.pal.bg),
        moving(
          Stack(
            fit: StackFit.expand,
            children: [layer(img(wallImage(cfg), q: FilterQuality.medium))],
          ),
          22,
        ),
        if (middle != null && !middleInFront) moving(middle!, -14),
        if (subj != null) moving(Stack(fit: StackFit.expand, children: [layer(img(subj))]), 22),
        if (middle != null && middleInFront) moving(middle!, -14),
        if (veil != null)
          FadeTransition(
            opacity: veil!,
            child: Stack(
              fit: StackFit.expand,
              children: [
                // blurred once per wallpaper, shown as a plain image; same
                // overscan as the wall so workspace drift never exposes an edge
                layer(
                  img(
                    cfg.blur != null && File(cfg.blur!).existsSync()
                        ? FileImage(File(cfg.blur!))
                        : (cfg.bundled ? const AssetImage('assets/wall/blur.jpg') : wallImage(cfg, w: 54)),
                    q: FilterQuality.medium,
                  ),
                ),
                layer(ColoredBox(color: cfg.pal.bg.withValues(alpha: 0.55))), // same overscan as the image
              ],
            ),
          ),
      ],
    );
  }
}

/// Lays its child out at natural size and scales it, taking up the scaled
/// space (Transform.scale would overlap neighbours).
class Scaled extends SingleChildRenderObjectWidget {
  const Scaled({super.key, required this.scale, super.child});
  final double scale;
  @override
  RenderObject createRenderObject(BuildContext context) => _RenderScaled(scale);
  @override
  void updateRenderObject(BuildContext context, _RenderScaled r) => r.scale = scale;
}

class _RenderScaled extends RenderProxyBox {
  _RenderScaled(this._scale);
  double _scale;
  set scale(double v) {
    if (v == _scale) return;
    _scale = v;
    markNeedsLayout();
  }

  @override
  void performLayout() {
    final c = constraints;
    child!.layout(BoxConstraints(maxWidth: c.maxWidth / _scale, maxHeight: c.maxHeight / _scale), parentUsesSize: true);
    size = c.constrain(child!.size * _scale);
  }

  @override
  void paint(PaintingContext context, Offset offset) {
    context.pushTransform(
      needsCompositing,
      offset,
      Matrix4.diagonal3Values(_scale, _scale, 1),
      (c, o) => c.paintChild(child!, o),
    );
  }

  @override
  bool hitTestChildren(BoxHitTestResult result, {required Offset position}) => result.addWithPaintTransform(
    transform: Matrix4.diagonal3Values(_scale, _scale, 1),
    position: position,
    hitTest: (r, p) => child!.hitTest(r, position: p),
  );

  @override
  void applyPaintTransform(RenderBox child, Matrix4 transform) => transform.scaleByDouble(_scale, _scale, 1, 1);
}

/// This month, Monday first, today filled.
class MonthGrid extends StatelessWidget {
  const MonthGrid({super.key, required this.now});
  final DateTime now;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final first = DateTime(now.year, now.month, 1);
    final days = DateTime(now.year, now.month + 1, 0).day;
    final lead = first.weekday - 1;
    Widget cell(String t, {bool today = false, Color? c}) => Container(
      width: 24,
      height: 22,
      alignment: Alignment.center,
      decoration: today ? BoxDecoration(color: p.primary, borderRadius: BorderRadius.circular(6)) : null,
      child: Text(
        t,
        style: R.mono(11, color: today ? p.bg : (c ?? p.fg), w: today ? FontWeight.w700 : FontWeight.w400),
      ),
    );
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(monthsEn[now.month - 1], style: R.eyebrow(p.primary, 1)),
        const SizedBox(height: 4),
        Row(
          mainAxisSize: MainAxisSize.min,
          children: [for (final d in 'MTWTFSS'.split('')) cell(d, c: p.muted)],
        ),
        for (var r = 0; r * 7 < lead + days; r++)
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              for (var k = 0; k < 7; k++)
                () {
                  final d = r * 7 + k - lead + 1;
                  return d < 1 || d > days ? cell('') : cell('$d', today: d == now.day);
                }(),
            ],
          ),
      ],
    );
  }
}

/// How much of today and of this year is gone, as two thin bars.
class DayProgress extends StatelessWidget {
  const DayProgress({super.key, required this.now});
  final DateTime now;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final day = (now.hour * 60 + now.minute) / 1440;
    final y0 = DateTime(now.year), y1 = DateTime(now.year + 1);
    final year = now.difference(y0).inMinutes / y1.difference(y0).inMinutes;
    Widget bar(String label, double v) => Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          SizedBox(width: 40, child: Text(label, style: R.eyebrow(p.muted, 0.8))),
          Container(
            width: 120,
            height: 5,
            decoration: BoxDecoration(color: p.muted.withValues(alpha: 0.25), borderRadius: BorderRadius.circular(3)),
            alignment: Alignment.centerLeft,
            child: FractionallySizedBox(
              widthFactor: v,
              child: Container(
                decoration: BoxDecoration(color: p.primary, borderRadius: BorderRadius.circular(3)),
              ),
            ),
          ),
          const SizedBox(width: 8),
          Text('${(v * 100).round()}%', style: R.mono(11, color: p.fg)),
        ],
      ),
    );
    return Column(mainAxisSize: MainAxisSize.min, children: [bar('DAY', day), bar('YEAR', year)]);
  }
}


/// Double tap without a double-tap recognizer: feed it every plain tap, it
/// says when one completes a pair (close in time and place). Children keep
/// their own taps with no added delay.
class TapCounter {
  DateTime _last = DateTime(0);
  Offset _at = Offset.zero;

  bool tap(Offset at) {
    final now = DateTime.now();
    final pair = now.difference(_last) < const Duration(milliseconds: 300) && (at - _at).distance < 48;
    _last = pair ? DateTime(0) : now;
    _at = at;
    return pair;
  }
}


/// Settle a panel the way the platform does: a critically damped spring that
/// carries the finger's fling [velocity] (in controller units per second),
/// instead of a fixed-length curve that ignores it.
TickerFuture springTo(AnimationController c, double target, {double velocity = 0}) {
  const spring = SpringDescription(mass: 1, stiffness: 520, damping: 2 * 1.0 * 22.8); // ratio 1, ~sqrt(520)
  return c.animateWith(SpringSimulation(spring, c.value, target, velocity)..tolerance = const Tolerance(distance: 0.001, velocity: 0.01));
}


/// Time as the user set it everywhere (bar, panels): 19:20 or 7:20.
String hhmm(DateTime n) {
  final mm = n.minute.toString().padLeft(2, '0');
  if (Store.cfg.value.hour24) return '${n.hour.toString().padLeft(2, '0')}:$mm';
  return '${n.hour % 12 == 0 ? 12 : n.hour % 12}:$mm';
}
