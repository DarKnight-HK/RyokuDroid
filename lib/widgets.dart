import 'dart:math';
import 'dart:async';
import 'dart:io';
import 'dart:ui' as ui;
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
    // the rule and the seal are the Ryoku look's; the others keep the words
    if (!R.look.kanji) {
      return Text(label.toUpperCase(), style: R.eyebrow(p.fg.withValues(alpha: 0.8), s * 1.1));
    }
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
/// An app's icon as the user set it up (Settings → Home → Icons, or the
/// app's long-press menu): its shape, colours, size, or a picture of their
/// own. [size] is the slot it fills before the user's icon size applies.
class AppIcon extends StatelessWidget {
  const AppIcon({super.key, required this.app, this.size = 40});
  final App app;
  final double size;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final c = Store.cfg.value;
    final s = size * c.iconScale;
    final px = (s * MediaQuery.devicePixelRatioOf(context)).round();
    Widget picture(ImageProvider prov, {Color? tint}) => Image(
      image: ResizeImage(prov, width: px, policy: ResizeImagePolicy.fit),
      width: s,
      height: s,
      fit: BoxFit.cover,
      gaplessPlayback: true,
      filterQuality: FilterQuality.medium,
      color: tint,
      colorBlendMode: tint == null ? null : BlendMode.srcIn,
    );
    final shape = c.iconShape;
    // the outline every shaped icon is cut to
    ShapeBorder outline() => switch (shape) {
      IconShape.circle || IconShape.system => const CircleBorder(),
      IconShape.squircle => ContinuousRectangleBorder(borderRadius: BorderRadius.circular(s * 0.62)),
      IconShape.rounded => RoundedRectangleBorder(borderRadius: BorderRadius.circular(s * 0.24)),
      IconShape.square => RoundedRectangleBorder(borderRadius: BorderRadius.circular(s * 0.06)),
    };
    Widget cut(Widget w) => ClipPath(clipper: ShapeBorderClipper(shape: outline()), child: w);
    // a legacy icon has no layers to cut: it sits on a plate in the shape
    Widget plated(Widget w, Color plate) => cut(
      ColoredBox(
        color: plate,
        child: SizedBox.square(
          dimension: s,
          child: Padding(padding: EdgeInsets.all(s * 0.16), child: w),
        ),
      ),
    );

    // the user's own picture beats everything else
    final own = c.iconImage(app.pkg);
    if (own != null && File(own).existsSync()) {
      return cut(picture(FileImage(File(own))));
    }

    // themed: the app's one-colour glyph on a tonal plate, as Android 13 draws it
    final ink = c.iconInk(p);
    if (c.iconStyle == IconStyle.themed && app.mono != null) {
      final plate = Color.alphaBlend(ink.withValues(alpha: 0.24), Color.alphaBlend(p.fg.withValues(alpha: 0.08), p.bg));
      return cut(
        ColoredBox(
          color: plate,
          child: picture(MemoryImage(app.mono!), tint: Color.lerp(ink, Colors.white, 0.2)),
        ),
      );
    }

    final Widget base = shape == IconShape.system
        ? picture(MemoryImage(app.icon))
        : app.full != null
        ? cut(picture(MemoryImage(app.full!)))
        : plated(picture(MemoryImage(app.icon)), const Color(0xFFF4F4F4));
    return switch (c.iconStyle) {
      IconStyle.original => base,
      IconStyle.grey => ColorFiltered(
        colorFilter: const ColorFilter.matrix([
          0.2126, 0.7152, 0.0722, 0, 0, //
          0.2126, 0.7152, 0.0722, 0, 0,
          0.2126, 0.7152, 0.0722, 0, 0,
          0, 0, 0, 1, 0,
        ]),
        child: base,
      ),
      // tinted, and themed for an app without a glyph of its own
      _ => ColorFiltered(colorFilter: _tint(p, ink, c.iconTint <= 0 ? 1 : c.iconTint), child: base),
    };
  }

  /// Greyscale luminance scaled into the primary hue, plus a lift toward fg
  /// so whites stay paper-coloured; [s] is how far (0 … 1).
  static ColorFilter _tint(Pal p, Color ink, double s) {
    double ch(Color c, int i) => (i == 0
        ? c.r
        : i == 1
        ? c.g
        : c.b);
    List<double> row(int i) {
      final k = ch(ink, i) * 0.85 + ch(p.fg, i) * 0.25;
      final keep = [0.0, 0.0, 0.0]..[i] = 1.0;
      return [
        keep[0] * (1 - s) + 0.2126 * k * s,
        keep[1] * (1 - s) + 0.7152 * k * s,
        keep[2] * (1 - s) + 0.0722 * k * s,
        0,
        ch(p.bg, i) * 255 * 0.15 * s,
      ];
    }

    return ColorFilter.matrix([...row(0), ...row(1), ...row(2), 0, 0, 0, 1, 0]);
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
  const BigClock({super.key, required this.style, this.scale = 1, this.date = true, this.opts, this.lum, this.dateLum});
  final ClockStyle style;
  final double? dateLum; // the same for the date line, which may sit over another part of the wall
  final double? lum; // wallpaper lightness behind: dark ink on a bright ground (glass digits excepted)
  final double scale;
  final bool date; // the date line under it (previews leave it off)
  final Map? opts; // the clock's own look (glass: material, weight, transparency)

  @override
  Widget build(BuildContext context) {
    final base = Pal.of(context);
    // glass is made of the wallpaper and reads on any ground; ink faces and
    // every date line turn dark over a bright one
    final p = base.inkFor(lum), pd = base.inkFor(dateLum ?? lum);
    // every style centred and shrunk to fit: big sizes never spill off-screen
    return ValueListenableBuilder(
      valueListenable: Clock.now,
      builder: (_, n, _) {
        final f = Store.cfg.value.dateFmt;
        final face = _face(style == ClockStyle.glass ? base : p, n, MediaQuery.textScalerOf(context));
        // shrink-wraps the face, so a small clock only takes its own space
        final dateText = !date || f == DateFmt.none || style == ClockStyle.minimal ? null : formatDate(n, f);
        return Align(
          widthFactor: 1,
          heightFactor: 1,
          child: FittedBox(
            fit: BoxFit.scaleDown,
            child: dateText == null
                ? face
                // glass reads like the classic lock screen: the date sits above the time
                : style == ClockStyle.glass
                ? Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Text(
                        f == DateFmt.kanji ? dateText : shortDate(n),
                        style: R.sans(21 * scale, pd.fg.withValues(alpha: 0.95), w: FontWeight.w600).copyWith(
                          height: 1,
                          shadows: [Shadow(color: pd.bg.withValues(alpha: 0.45), blurRadius: 12)],
                        ),
                      ),
                      SizedBox(height: 12 * scale),
                      face,
                    ],
                  )
                : Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      face,
                      SizedBox(height: 12 * scale),
                      InkText(
                        formatDate(n, f),
                        letters: true,
                        style: (f == DateFmt.kanji ? R.jp(18 * scale, color: pd.fg) : R.eyebrow(pd.fg, 1.3 * scale))
                            .copyWith(shadows: [Shadow(color: pd.bg.withValues(alpha: 0.7), blurRadius: 10)]),
                      ),
                    ],
                  ),
          ),
        );
      },
    );
  }

  Widget _face(Pal p, DateTime n, TextScaler ts) {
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
            .digits(sz * scale, color: c, w: FontWeight.w700, track: -sz * scale / 22)
            .copyWith(height: 0.95, shadows: glow);
        switch (style) {
          case ClockStyle.stacked:
            return Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Row(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    InkText(hh, style: big(main, 132)),
                    Padding(
                      padding: EdgeInsets.only(left: 8 * scale),
                      child: InkText('$wd\n曜', style: R.jp(30 * scale, color: p.primary).copyWith(height: 1.1)),
                    ),
                  ],
                ),
                SizedBox(height: 14 * scale),
                InkText(mm, style: big(accent, 132)),
              ],
            );
          case ClockStyle.inline:
            return Row(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                InkText(hh, style: big(main, 92)),
                InkText(':', style: big(accent, 92)),
                InkText(mm, style: big(main, 92)),
              ],
            );
          case ClockStyle.bubble:
            // heavy flat digits that just touch side by side; the minutes row
            // tucks up into the hours and throws a soft shadow onto them
            final fill = Color.lerp(main, accent, 0.25)!;
            final sz = ts.scale(170 * scale);
            // both rows unpositioned: the stack is as wide as the wider row
            return Stack(
              clipBehavior: Clip.none,
              alignment: Alignment.topCenter,
              children: [
                _Bubbles(hh, sz, fill, p.bg),
                Padding(padding: EdgeInsets.only(top: sz * 0.7), child: _Bubbles(mm, sz, fill, p.bg)),
              ],
            );
          case ClockStyle.outline:
            final stroke = Paint()
              ..style = PaintingStyle.stroke
              ..strokeWidth = 2.4 * scale
              ..color = main;
            return Padding(
              padding: EdgeInsets.all(1.5 * scale), // half the stroke sits outside the ink
              child: InkText(
                '$hh:$mm',
                style: TextStyle(
                  fontFamily: 'Bubble',
                  fontSize: 100 * scale,
                  height: 1,
                  letterSpacing: 5 * scale, // outlines must not run into each other or the colon
                  foreground: stroke,
                ),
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
                InkText(
                  a,
                  letters: true,
                  style: R.digits(30 * scale, color: accent, w: FontWeight.w700).copyWith(shadows: glow, height: 1.1),
                ),
                SizedBox(height: 6 * scale),
                InkText(
                  b,
                  letters: true,
                  style: R
                      .digits(54 * scale, color: main, w: FontWeight.w700, track: -1)
                      .copyWith(shadows: glow, height: 1.05),
                ),
              ],
            );
          case ClockStyle.kanji:
            return Row(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                InkText(
                  _kanji(n.hour) + '時',
                  style: R.jp(64 * scale, color: main).copyWith(shadows: glow, height: 1.05),
                ),
                SizedBox(width: 10 * scale),
                Padding(
                  padding: EdgeInsets.only(top: 90 * scale),
                  child: InkText(
                    '${_kanji(n.minute)}分',
                    style: R.jp(40 * scale, color: accent).copyWith(shadows: glow),
                  ),
                ),
              ],
            );
          case ClockStyle.glass:
            return GlassTime(now: n, hh: hh, mm: mm, size: 190 * scale, main: main, shade: p.bg, glow: cfg.clockGlow, look: GlassLook.of(opts));
          case ClockStyle.minimal:
            return Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                InkText(
                  '$hh:$mm',
                  style: R.digits(56 * scale, color: p.fg, w: FontWeight.w400, track: 6 * scale),
                ),
                SizedBox(height: 12 * scale),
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

/// "Mon 14 Dec", the way the classic lock screen writes it above the time.
String shortDate(DateTime n) {
  String t(String s) => s[0] + s.substring(1).toLowerCase();
  return '${t(weekdayEn[n.weekday - 1])} ${n.day} ${t(monthsEn[n.month - 1])}';
}

/// The glass clock's own look, kept in the clock's style map.
class GlassLook {
  const GlassLook({this.glass = true, this.weight = 300, this.clear = 0.55});
  final bool glass; // glass shows the wallpaper through; solid is an opaque tint
  final double weight; // 200..700
  final double clear; // glass transparency, 0 frosted .. 1 clear

  factory GlassLook.of(Map? m) => GlassLook(
    glass: m?['glass'] as bool? ?? true,
    weight: (m?['wght'] as num?)?.toDouble() ?? 300,
    clear: (m?['clear'] as num?)?.toDouble() ?? 0.55,
  );
}

/// A small decode of the wallpaper for glass to show through. Upscaled, it is
/// already soft, like the wall seen through frosted glass; one tiny texture.
class WallSample {
  static final image = ValueNotifier<ui.Image?>(null);
  static String? _key;
  static ImageStream? _stream;
  static ImageStreamListener? _listener;

  static void load(Cfg c) {
    final key = c.wall ?? '<bundled>';
    if (key == _key) return;
    _key = key;
    if (_listener != null) _stream?.removeListener(_listener!);
    _stream = wallImage(c, w: 260).resolve(ImageConfiguration.empty);
    _listener = ImageStreamListener((info, _) => image.value = info.image);
    _stream!.addListener(_listener!);
  }
}

/// Tall glass numerals. Each digit rolls on its own when it changes, like
/// numbers do across the system: the old one rises and fades out through a
/// blur while the new one comes up from below; unchanged digits keep still.
class GlassTime extends StatefulWidget {
  const GlassTime({
    super.key,
    required this.now,
    required this.hh,
    required this.mm,
    required this.size,
    required this.main,
    required this.shade,
    required this.glow,
    required this.look,
  });
  final DateTime now;
  final String hh, mm;
  final double size;
  final Color main, shade;
  final bool glow;
  final GlassLook look;

  @override
  State<GlassTime> createState() => _GlassTimeState();
}

class _GlassTimeState extends State<GlassTime> {
  bool _animate = false;

  @override
  void didUpdateWidget(GlassTime old) {
    super.didUpdateWidget(old);
    // a minute ticking over rolls; a jump (screen was off, time changed) doesn't
    final d = widget.now.difference(old.now).inSeconds;
    _animate = d > 0 && d <= 90;
  }

  @override
  Widget build(BuildContext context) {
    final w = widget;
    final scaler = MediaQuery.textScalerOf(context);
    final fs = scaler.scale(w.size);
    final style = TextStyle(
      fontFamily: 'Tall',
      fontSize: w.size,
      height: 1,
      fontVariations: [FontVariation('wght', w.look.weight)],
      color: Colors.white,
    );
    final cfg = Store.cfg.value;
    WallSample.load(cfg);
    final h = fs * (0.817 + 0.009); // digit ink height
    final widths = <String, double>{};
    double widthOf(String ch) => widths.putIfAbsent(ch, () {
      final tp = TextPainter(
        text: TextSpan(text: ch, style: style),
        textDirection: TextDirection.ltr,
        textScaler: scaler,
      )..layout();
      final v = tp.width - 2 * 0.03 * fs;
      tp.dispose();
      return v;
    });
    final rim = max(1.0, fs * 0.0075);
    final dot = fs * (0.045 + w.look.weight / 700 * 0.05);

    // One glyph, as glass or solid. Only the wallpaper lens needs a mask (it
    // follows the tilt); frost, fill and rim are gradients painted straight
    // into the glyph. A mask is an offscreen pass every frame, and Impeller
    // replays them all on each parallax step: 4 per digit cost 20 passes,
    // now it is 1 per digit. The gradients run top to bottom, so they line
    // up on every digit whatever its place in the row.
    Paint grad(List<Color> colors, {List<double>? stops, bool stroke = false}) => Paint()
      ..style = stroke ? PaintingStyle.stroke : PaintingStyle.fill
      ..strokeWidth = rim
      ..shader = ui.Gradient.linear(Offset.zero, Offset(0, h), colors, stops);
    Widget glyph(String ch) {
      Widget shape({Color? fill, Paint? paint, List<Shadow>? shadows}) => ch == ':'
          ? CustomPaint(
              size: Size(dot * 2.4, h),
              painter: _Dots(dot, fill, paint, shadows),
            )
          : InkText(ch, style: style.copyWith(color: paint == null ? fill : null, foreground: paint, shadows: shadows));
      Widget masked(Shader Function(Rect) shader, Widget child) =>
          ShaderMask(blendMode: BlendMode.srcIn, shaderCallback: shader, child: child);
      final white = shape(fill: Colors.white);
      final look = w.look;
      final frost = 1 - look.clear;
      return Stack(
        children: [
          if (w.glow)
            shape(
              fill: Colors.transparent,
              shadows: [Shadow(color: w.shade.withValues(alpha: 0.28), blurRadius: fs * 0.07, offset: Offset(0, fs * 0.015))],
            ),
          if (look.glass) ...[
            // the wallpaper behind, lensed through the glyph
            ValueListenableBuilder(
              valueListenable: WallSample.image,
              builder: (context, img, _) => img == null
                  // wallpaper not decoded yet: a plain tint for that first frame
                  ? shape(paint: grad([w.main.withValues(alpha: 0.35), w.main.withValues(alpha: 0.2)]))
                  : Builder(
                      builder: (ctx) => masked(
                        (r) =>
                            _wallShader(ctx, r, img, cfg) ??
                            LinearGradient(colors: [w.main.withValues(alpha: 0.35), w.main.withValues(alpha: 0.2)]).createShader(r),
                        white,
                      ),
                    ),
            ),
            // frost: a milky haze, thicker at the top where light enters
            shape(
              paint: grad([
                Color.lerp(Colors.white, w.main, 0.25)!.withValues(alpha: 0.12 + 0.55 * frost),
                Color.lerp(Colors.white, w.main, 0.45)!.withValues(alpha: 0.06 + 0.35 * frost),
              ]),
            ),
          ] else
            shape(paint: grad([Color.lerp(w.main, Colors.white, 0.72)!, Color.lerp(w.main, Colors.white, 0.5)!])),
          // the rim: lit from above, a glint low down
          shape(
            paint: grad(
              [
                Colors.white.withValues(alpha: look.glass ? 0.95 : 0.6),
                Colors.white.withValues(alpha: look.glass ? 0.28 : 0.1),
                Colors.white.withValues(alpha: look.glass ? 0.7 : 0.35),
              ],
              stops: const [0, 0.55, 1],
              stroke: true,
            ),
          ),
        ],
      );
    }

    final chars = '${w.hh}:${w.mm}'.split('');
    final gap = fs * 0.025;
    return RepaintBoundary(
      // taller than the font draws them: the classic lock screen proportions
      child: Stretched(
        sx: 1,
        sy: 1.3,
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            for (var i = 0; i < chars.length; i++) ...[
              if (i > 0) SizedBox(width: gap),
              // keyed from the right: minutes stay minutes when the hour gains a digit
              _Roll(
                key: ValueKey(chars.length - i),
                ch: chars[i],
                animate: _animate,
                height: h,
                widthOf: (c) => c == ':' ? dot * 2.4 : widthOf(c),
                face: glyph,
              ),
            ],
          ],
        ),
      ),
    );
  }

  /// The wallpaper as drawn on screen, mapped into this glyph's own space and
  /// magnified a little about it, like a lens. Null until laid out.
  Shader? _wallShader(BuildContext ctx, Rect bounds, ui.Image img, Cfg cfg) {
    final ro = ctx.findRenderObject();
    if (ro is! RenderBox || !ro.attached) return null;
    final screen = MediaQuery.sizeOf(ctx);
    final toScreen = ro.getTransformTo(null);
    final inv = Matrix4.tryInvert(toScreen);
    if (inv == null) return null;
    final iw = img.width.toDouble(), ih = img.height.toDouble();
    final c = max(screen.width / iw, screen.height / ih);
    final ox = (screen.width - iw * c) * (cfg.wallX + 1) / 2, oy = (screen.height - ih * c) * (cfg.wallY + 1) / 2;
    final over = 1 + 2 * (22 * cfg.parallax + 0.025 * screen.width + 6) / screen.width;
    final k = over * cfg.wallZoom;
    final t = Parallax.tilt.value;
    final cx = screen.width / 2, cy = screen.height / 2;
    // the glyph's centre on screen, for the lens
    final gc = MatrixUtils.transformPoint(toScreen, bounds.center);
    const lens = 1.08;
    final m = Matrix4.identity()
      ..multiply(inv)
      ..translateByDouble(gc.dx, gc.dy, 0, 1)
      ..scaleByDouble(lens, lens, 1, 1)
      ..translateByDouble(-gc.dx, -gc.dy, 0, 1)
      ..translateByDouble(t.dx * 22 * cfg.parallax, t.dy * 22 * 0.7 * cfg.parallax, 0, 1)
      ..translateByDouble(cx, cy, 0, 1)
      ..scaleByDouble(k, k, 1, 1)
      ..translateByDouble(-cx, -cy, 0, 1)
      ..translateByDouble(ox, oy, 0, 1)
      ..scaleByDouble(c, c, 1, 1);
    return ImageShader(img, TileMode.clamp, TileMode.clamp, m.storage, filterQuality: FilterQuality.medium);
  }
}

/// One character that rolls to its next value.
class _Roll extends StatefulWidget {
  const _Roll({
    super.key,
    required this.ch,
    required this.animate,
    required this.height,
    required this.widthOf,
    required this.face,
  });
  final String ch;
  final bool animate;
  final double height;
  final double Function(String) widthOf;
  final Widget Function(String) face;

  @override
  State<_Roll> createState() => _RollState();
}

class _RollState extends State<_Roll> with SingleTickerProviderStateMixin {
  late final AnimationController c = AnimationController(vsync: this, duration: const Duration(milliseconds: 760))
    ..value = 1;
  String? _old;

  @override
  void didUpdateWidget(_Roll o) {
    super.didUpdateWidget(o);
    if (o.ch == widget.ch) return;
    if (widget.animate) {
      _old = o.ch;
      c.forward(from: 0);
    } else {
      _old = null;
      c.value = 1;
    }
  }

  @override
  void dispose() {
    c.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => AnimatedBuilder(
    animation: c,
    builder: (_, _) {
      final now = widget.face(widget.ch);
      if (_old == null || c.value >= 1) {
        return SizedBox(width: widget.widthOf(widget.ch), height: widget.height, child: Center(child: now));
      }
      // a soft spring-like ease: quick away, settling in
      final t = Curves.easeOutCubic.transform(c.value);
      final w = ui.lerpDouble(widget.widthOf(_old!), widget.widthOf(widget.ch), t)!;
      final travel = widget.height * 0.38;
      Widget layer(Widget child, double dy, double opacity, double blur) {
        var x = child;
        if (blur > 0.2) x = ImageFiltered(imageFilter: ui.ImageFilter.blur(sigmaX: blur * 0.25, sigmaY: blur), child: x);
        return Transform.translate(
          offset: Offset(0, dy),
          child: Opacity(opacity: opacity.clamp(0.0, 1.0), child: x),
        );
      }

      final out = Curves.easeIn.transform((c.value * 1.6).clamp(0.0, 1.0)); // the old one leaves early
      return SizedBox(
        width: w,
        height: widget.height,
        child: Stack(
          clipBehavior: Clip.none,
          alignment: Alignment.center,
          children: [
            layer(widget.face(_old!), -travel * out, 1 - out, 12 * out),
            layer(now, travel * (1 - t), t * 1.15, 12 * (1 - t)),
          ],
        ),
      );
    },
  );
}

/// The colon as two round dots, filled or outlined.
class _Dots extends CustomPainter {
  _Dots(this.d, this.fill, this.stroke, this.shadows);
  final double d;
  final Color? fill;
  final Paint? stroke; // any paint: a gradient fill or the rim's stroke
  final List<Shadow>? shadows;

  @override
  void paint(Canvas c, Size size) {
    final x = size.width / 2;
    for (final y in [size.height * 0.36, size.height * 0.7]) {
      final o = Offset(x, y);
      for (final s in shadows ?? const <Shadow>[]) {
        c.drawCircle(o + s.offset, d / 2, Paint()..color = s.color..maskFilter = MaskFilter.blur(BlurStyle.normal, s.blurSigma));
      }
      // drawn squashed: the clock is stretched 1.3× tall, so they land round
      final r = Rect.fromCenter(center: o, width: d, height: d / 1.3);
      if (fill != null) c.drawOval(r, Paint()..color = fill!);
      if (stroke != null) c.drawOval(r, stroke!);
    }
  }

  @override
  bool shouldRepaint(_Dots o) => o.d != d || o.fill != fill || o.stroke != stroke;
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

  /// Digit ink height and its offset inside the font's line box, in em.
  static const ink = 0.729, _lead = 0.024;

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
    // pack by each glyph's real advance, pulled in slightly so they kiss;
    // measured and drawn unscaled so the two always agree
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
    final side = size * 0.02;
    return SizedBox(
      width: x + kiss - 2 * side,
      height: size * ink,
      child: Stack(
        clipBehavior: Clip.none,
        children: [
          for (var k = 0; k < digits.length; k++)
            Positioned(
              left: xs[k] - side,
              top: -size * _lead,
              child: Text(digits[k], style: st, textScaler: TextScaler.noScaling),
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
  const CellMeter({super.key, required this.sims, required this.ims, required this.wifi, this.air = false});
  final List<Sim> sims;
  final List<String> ims;
  final bool wifi;
  final bool air; // airplane mode: one glyph instead of dead bars

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    if (air && !wifi) return Text('󰀝', style: R.mono(12, color: p.fg));
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        if (air) ...[Text('󰀝', style: R.mono(11, color: p.fg)), const SizedBox(width: 5)],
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
        for (final s in air ? const <Sim>[] : sims) ...[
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
  static StreamSubscription? _sub;
  static bool _on = false; // the screen that shows the scene wants it
  static final _holds = <Object>{}; // things covering the scene right now
  static Offset _smooth = Offset.zero;

  static void start() {
    _on = true;
    _apply();
  }

  static void stop() {
    _on = false;
    _apply();
  }

  /// A page, sheet or panel covering the whole scene: no sensor, no frames
  /// until it is gone ([who] identifies the cover).
  static void hold(Object who, bool covered) {
    if (covered ? _holds.add(who) : _holds.remove(who)) _apply();
  }

  static void _apply() {
    final run = _on && _holds.isEmpty && Store.cfg.value.parallax > 0;
    if (!run) {
      _sub?.cancel();
      _sub = null;
      return;
    }
    _listen(fast: true);
  }

  // Game rate (50 Hz) while the phone moves: at 5 Hz a tilt reached the
  // screen in steps, late. Lying still, 50 Hz delivered to the main thread
  // cost ~7% CPU for nothing: drop to 5 Hz until it moves again.
  static bool _fast = true;
  static int _still = 0; // samples in a row without real movement
  static Offset _last = Offset.zero;

  static void _listen({required bool fast}) {
    if (_sub != null && _fast == fast) return;
    _sub?.cancel();
    _fast = fast;
    _still = 0;
    _sub = accelerometerEventStream(
      samplingPeriod: fast ? SensorInterval.gameInterval : SensorInterval.normalInterval,
    ).listen(_sample);
  }

  /// Runs at the sensor's rate, no ticker of its own: the ease advances one
  /// step per sample (~70 ms time constant at 50 Hz), and a step is only
  /// published when it moves a layer by a third of a pixel or more. A phone
  /// lying still keeps sampling but draws nothing; one in the hand draws at
  /// most 50 frames a second, never the display's full rate.
  static void _sample(AccelerometerEvent e) {
    final raw = Offset((-e.x / 4).clamp(-1.0, 1.0), ((e.y - 6) / 4).clamp(-1.0, 1.0));
    // against where it came to rest, not the last sample: sensor noise jitters
    // sample to sample but never drifts this far
    final moved = (raw - _last).distance > 0.05;
    if (moved) _last = raw;
    if (!_fast) {
      if (moved) _listen(fast: true); // picked up: smooth again from the next sample
      return;
    }
    _still = moved ? 0 : _still + 1;
    if (_still > 75) {
      _listen(fast: false); // ~1.5 s at rest and the scene has settled
      return;
    }
    _smooth = Offset.lerp(_smooth, raw, 0.45)!; // takes the sensor's shimmer out
    final next = Offset.lerp(tilt.value, _smooth, 0.25)!;
    final px = 22 * Store.cfg.value.parallax; // layer travel per unit of tilt
    if ((next - tilt.value).distance * px < 0.33) return;
    tilt.value = next;
  }
}

ImageProvider wallImage(Cfg c, {int? w}) {
  final base = c.wall == null ? const AssetImage('assets/wall/wall.jpg') as ImageProvider : FileImage(File(c.wall!));
  return w == null ? base : ResizeImage(base, width: w, policy: ResizeImagePolicy.fit);
}

/// The wallpaper decoded at the size it is drawn (cover fit, with overscan),
/// not at the file's: a 4K file would otherwise hold 33 MB of texture. Which
/// side limits a cover fit depends on the picture's shape, known from the
/// brightness grid; until then decode by width, the usual case for a phone.
ImageProvider _coverDecode(Cfg c, ImageProvider base, MediaQueryData mq, double over) {
  final aspect = c.wallLum.length == 401 ? c.wallLum[400] : 0.0;
  final w = mq.size.width * mq.devicePixelRatio * over, h = mq.size.height * mq.devicePixelRatio * over;
  return aspect > w / h
      ? ResizeImage(base, height: h.round(), policy: ResizeImagePolicy.fit)
      : ResizeImage(base, width: w.round(), policy: ResizeImagePolicy.fit);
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

    // Each layer is its own repaint boundary and so is what it carries: a tilt
    // frame only re-offsets two layers, it never repaints them or the screen
    // around them (dock, icons, bars), so parallax costs no frame time.
    Widget moving(Widget child, double k) => strength <= 0
        ? child
        : RepaintBoundary(
            child: ValueListenableBuilder(
              valueListenable: Parallax.tilt,
              child: RepaintBoundary(child: child),
              builder: (_, t, ch) =>
                  Transform.translate(offset: Offset(t.dx * k * strength, t.dy * k * 0.7 * strength), child: ch),
            ),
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
            children: [layer(img(_coverDecode(cfg, wallImage(cfg), mq, over * cfg.wallZoom), q: FilterQuality.medium))],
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

// ------------------------------------------------------------------ ink-tight text

/// How far glyphs reach from the baseline, in em, measured from the font
/// files: [top]/[bottom] for digits above/below the baseline, [ltop]/[lbottom]
/// for lowercase words, [side] the narrowest side bearing. ([asc]/[desc] are
/// the fonts' own line metrics, kept for reference: the engine is asked instead.)
typedef _Ink = ({double asc, double desc, double top, double bottom, double ltop, double lbottom, double side});

const _inks = <String, _Ink>{
  'Mono': (asc: 1.02, desc: 0.30, top: 0.74, bottom: 0.012, ltop: 0.786, lbottom: 0.18, side: 0.045),
  'Bubble': (asc: 1.011, desc: 0.353, top: 0.717, bottom: 0.012, ltop: 0.717, lbottom: 0.012, side: 0.02),
  'Jp': (asc: 1.16, desc: 0.288, top: 0.841, bottom: 0.085, ltop: 0.841, lbottom: 0.085, side: 0.03),
  'Tall': (asc: 1.193, desc: 0.289, top: 0.817, bottom: 0.009, ltop: 0.817, lbottom: 0.19, side: 0.03),
};

/// Text whose box is its ink, not the font's line box. A clock's digits use
/// about 0.75 em of a 1.3 em line: without this its frame, hit area and
/// spacing carry a quarter of empty space under the digits.
class InkText extends StatelessWidget {
  const InkText(this.text, {super.key, required this.style, this.textAlign = TextAlign.center, this.letters = false});
  final String text;
  final TextStyle style;
  final TextAlign textAlign;
  final bool letters; // lowercase words: ascenders and descenders count

  @override
  Widget build(BuildContext context) {
    final m = _inks[style.fontFamily];
    final t = Text(text, style: style, textAlign: textAlign, softWrap: false);
    if (m == null) return t;
    final scaler = MediaQuery.textScalerOf(context);
    final fs = scaler.scale(style.fontSize ?? 14);
    // where the engine really puts the baselines (its line box depends on the
    // font's tables, the height multiplier and the platform: ask, don't guess)
    // the style Text will really use: the ambient default merged in
    final eff = DefaultTextStyle.of(context).style.merge(style);
    final tp = TextPainter(
      text: TextSpan(text: text, style: eff),
      textDirection: TextDirection.ltr,
      textAlign: textAlign,
      textScaler: scaler,
    )..layout();
    final lines = tp.computeLineMetrics();
    final h = tp.height;
    tp.dispose();
    if (lines.isEmpty) return t;
    final top = lines.first.baseline - (letters ? m.ltop : m.top) * fs;
    final bottom = h - lines.last.baseline - (letters ? m.lbottom : m.bottom) * fs;
    final ls = style.letterSpacing ?? 0; // also added after the last glyph
    return _Trim(top: top, bottom: bottom, left: m.side * fs, right: m.side * fs + ls, child: t);
  }
}

class _Trim extends SingleChildRenderObjectWidget {
  const _Trim({required this.top, required this.bottom, required this.left, required this.right, super.child});
  final double top, bottom, left, right;
  @override
  RenderObject createRenderObject(BuildContext context) => _RenderTrim(EdgeInsets.fromLTRB(left, top, right, bottom));
  @override
  void updateRenderObject(BuildContext context, _RenderTrim r) => r.trim = EdgeInsets.fromLTRB(left, top, right, bottom);
}

/// Lays the child out at its natural size and reports that size minus [trim];
/// paints it shifted so the trimmed box lines up with the ink. Negative trim grows the box.
class _RenderTrim extends RenderProxyBox {
  _RenderTrim(this._trim);
  EdgeInsets _trim;
  set trim(EdgeInsets v) {
    if (v == _trim) return;
    _trim = v;
    markNeedsLayout();
  }

  @override
  void performLayout() {
    child!.layout(const BoxConstraints(), parentUsesSize: true);
    final w = child!.size.width - _trim.horizontal, h = child!.size.height - _trim.vertical;
    size = constraints.constrain(Size(w < 0 ? 0 : w, h < 0 ? 0 : h));
  }

  @override
  double? computeDistanceToActualBaseline(TextBaseline b) {
    final d = child!.getDistanceToActualBaseline(b);
    return d == null ? null : d - _trim.top;
  }

  @override
  void paint(PaintingContext context, Offset offset) =>
      context.paintChild(child!, offset - Offset(_trim.left, _trim.top));

  @override
  bool hitTestChildren(BoxHitTestResult result, {required Offset position}) => result.addWithPaintOffset(
    offset: -Offset(_trim.left, _trim.top),
    position: position,
    hitTest: (r, p) => child!.hitTest(r, position: p),
  );

  @override
  void applyPaintTransform(RenderBox child, Matrix4 transform) => transform.translateByDouble(-_trim.left, -_trim.top, 0, 1);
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

/// Stretches its child to [sx] × [sy] of its natural size and takes up that
/// space: the frame's edge handles change a widget's width and height.
class Stretched extends SingleChildRenderObjectWidget {
  const Stretched({super.key, required this.sx, required this.sy, super.child});
  final double sx, sy;
  @override
  RenderObject createRenderObject(BuildContext context) => _RenderStretched(sx, sy);
  @override
  void updateRenderObject(BuildContext context, _RenderStretched r) => r.set(sx, sy);
}

class _RenderStretched extends RenderProxyBox {
  _RenderStretched(this._sx, this._sy);
  double _sx, _sy;
  void set(double sx, double sy) {
    if (sx == _sx && sy == _sy) return;
    _sx = sx;
    _sy = sy;
    markNeedsLayout();
  }

  Matrix4 get _m => Matrix4.diagonal3Values(_sx, _sy, 1);

  @override
  void performLayout() {
    final c = constraints;
    child!.layout(BoxConstraints(maxWidth: c.maxWidth / _sx, maxHeight: c.maxHeight / _sy), parentUsesSize: true);
    size = c.constrain(Size(child!.size.width * _sx, child!.size.height * _sy));
  }

  @override
  void paint(PaintingContext context, Offset offset) =>
      context.pushTransform(needsCompositing, offset, _m, (c, o) => c.paintChild(child!, o));

  @override
  bool hitTestChildren(BoxHitTestResult result, {required Offset position}) => result.addWithPaintTransform(
    transform: _m,
    position: position,
    hitTest: (r, p) => child!.hitTest(r, position: p),
  );

  @override
  void applyPaintTransform(RenderBox child, Matrix4 transform) => transform.scaleByDouble(_sx, _sy, 1, 1);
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
  final f = c.animateWith(SpringSimulation(spring, c.value, target, velocity)..tolerance = const Tolerance(distance: 0.001, velocity: 0.01));
  // the spring settles within its tolerance, not on the target: land exactly,
  // or a "closed" panel rests at 0.0004 and its full-screen layer keeps eating taps
  f.then((_) {
    if (!c.isAnimating) c.value = target;
  }, onError: (_) {});
  return f;
}


/// Time as the user set it everywhere (bar, panels): 19:20 or 7:20.
String hhmm(DateTime n) {
  final mm = n.minute.toString().padLeft(2, '0');
  if (Store.cfg.value.hour24) return '${n.hour.toString().padLeft(2, '0')}:$mm';
  return '${n.hour % 12 == 0 ? 12 : n.hour % 12}:$mm';
}
