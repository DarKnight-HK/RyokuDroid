import 'dart:async';
import 'dart:io';
import 'dart:typed_data';
import 'dart:ui' show DisplayFeatureType;

import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';
import 'package:sensors_plus/sensors_plus.dart';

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

String dateLine(DateTime n) =>
    '${weekdayEn[n.weekday - 1]} · ${n.day.toString().padLeft(2, '0')} ${monthsEn[n.month - 1]}';

class BigClock extends StatelessWidget {
  const BigClock({super.key, required this.style, this.scale = 1});
  final ClockStyle style;
  final double scale;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return ValueListenableBuilder(
      valueListenable: Clock.now,
      builder: (_, n, _) {
        final hh = n.hour.toString().padLeft(2, '0');
        final mm = n.minute.toString().padLeft(2, '0');
        final wd = weekdayJp[n.weekday - 1];
        final glow = [
          Shadow(color: p.bg.withValues(alpha: 0.55), blurRadius: 18, offset: const Offset(0, 2)), // legible on bright walls
          Shadow(color: p.primary.withValues(alpha: 0.35), blurRadius: 28),
        ];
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
                    Text(hh, style: big(p.fg, 132)),
                    Padding(
                      padding: EdgeInsets.only(top: 14 * scale, left: 6 * scale),
                      child: Text('$wd\n曜', style: R.jp(30 * scale, color: p.primary).copyWith(height: 1.1)),
                    ),
                  ],
                ),
                Text(mm, style: big(p.primary, 132)),
              ],
            );
          case ClockStyle.inline:
            return Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Text(hh, style: big(p.fg, 92)),
                Text(':', style: big(p.primary, 92)),
                Text(mm, style: big(p.fg, 92)),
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
                Eyebrow(dateLine(n), s: scale),
              ],
            );
        }
      },
    );
  }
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
    // soft cutout edges: a half-res decode is 4x cheaper
    final subj = depth && cfg.depth ? subjectImage(cfg, w: pxW ~/ 2) : null;

    Widget img(ImageProvider p, {FilterQuality q = FilterQuality.low}) => Image(
      image: p,
      fit: BoxFit.cover,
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

    const over = 1.06; // overscan so parallax never reveals edges
    // no RepaintBoundary here: an image is one textured quad, caching it would
    // only allocate another full-screen texture.
    Widget layer(Widget w) => Positioned.fill(
      child: Transform.scale(scale: over, child: w),
    );

    return Stack(
      fit: StackFit.expand,
      children: [
        ColoredBox(color: cfg.pal.bg),
        moving(
          Stack(
            fit: StackFit.expand,
            children: [layer(img(wallImage(cfg, w: pxW)))],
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
                Positioned.fill(child: ColoredBox(color: cfg.pal.bg.withValues(alpha: 0.55))),
              ],
            ),
          ),
      ],
    );
  }
}
