import 'dart:math';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// 編 — the bits shared by the home and lock editors: jiggling icons,
/// "−" badges, the app picker and the clock sheet.

/// Wobbles its child while [wobble] runs; neighbours swing the other way.
class Jiggle extends StatelessWidget {
  const Jiggle({super.key, required this.wobble, required this.index, required this.child, this.onRemove});
  final Animation<double> wobble;
  final int index;
  final Widget child;
  final VoidCallback? onRemove;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final dir = index.isEven ? 1.0 : -1.0;
    return Stack(
      clipBehavior: Clip.none,
      children: [
        AnimatedBuilder(
          animation: wobble,
          builder: (_, c) => Transform.rotate(angle: (wobble.value - 0.5) * 0.05 * dir, child: c),
          child: child,
        ),
        if (onRemove != null)
          Positioned(
            top: -6,
            left: -6,
            child: GestureDetector(
              onTap: () {
                HapticFeedback.selectionClick();
                onRemove!();
              },
              child: Container(
                width: 22,
                height: 22,
                alignment: Alignment.center,
                decoration: BoxDecoration(
                  color: p.bg.withValues(alpha: 0.9),
                  shape: BoxShape.circle,
                  border: Border.all(color: p.muted.withValues(alpha: 0.6)),
                ),
                child: Container(width: 9, height: 2, color: p.fg),
              ),
            ),
          ),
      ],
    );
  }
}

/// Dashed "+" slot that matches an icon's footprint.
class AddSlot extends StatelessWidget {
  const AddSlot({super.key, required this.size, required this.onTap});
  final double size;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return GestureDetector(
      onTap: onTap,
      child: Container(
        width: size,
        height: size,
        alignment: Alignment.center,
        decoration: BoxDecoration(
          color: p.primary.withValues(alpha: 0.08),
          borderRadius: BorderRadius.circular(size * 0.28),
          border: Border.all(color: p.primary.withValues(alpha: 0.5)),
        ),
        child: Text('+', style: R.mono(size * 0.45, color: p.primary)),
      ),
    );
  }
}

/// Bottom sheet listing [apps] with a filter; resolves to the tapped one.
Future<App?> pickApp(BuildContext context, List<App> apps) {
  return showModalBottomSheet<App>(
    context: context,
    isScrollControlled: true,
    backgroundColor: Colors.transparent,
    builder: (ctx) => _Picker(apps: apps),
  );
}

class _Picker extends StatefulWidget {
  const _Picker({required this.apps});
  final List<App> apps;
  @override
  State<_Picker> createState() => _PickerState();
}

class _PickerState extends State<_Picker> {
  String q = '';

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final list = widget.apps.where((a) => a.label.toLowerCase().contains(q)).toList();
    final mq = MediaQuery.of(context);
    return Padding(
      padding: EdgeInsets.fromLTRB(12, mq.size.height * 0.2, 12, mq.viewInsets.bottom + mq.padding.bottom + 12),
      child: Panel(
        alpha: 0.96,
        padding: const EdgeInsets.fromLTRB(14, 14, 14, 6),
        child: Column(
          children: [
            const Eyebrow('add app'),
            const SizedBox(height: 8),
            TextField(
              style: R.mono(14, color: p.fg),
              cursorColor: p.primary,
              decoration: InputDecoration(
                isDense: true,
                hintText: 'filter…',
                hintStyle: R.mono(14, color: p.muted),
                enabledBorder: UnderlineInputBorder(borderSide: BorderSide(color: p.muted.withValues(alpha: 0.4))),
                focusedBorder: UnderlineInputBorder(borderSide: BorderSide(color: p.primary)),
              ),
              onChanged: (v) => setState(() => q = v.toLowerCase()),
            ),
            const SizedBox(height: 6),
            Expanded(
              child: ListView.builder(
                itemCount: list.length,
                itemExtent: 56,
                itemBuilder: (_, i) => InkWell(
                  onTap: () => Navigator.pop(context, list[i]),
                  child: Row(
                    children: [
                      Tinted(icon: list[i].icon, size: 34),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Text(
                          list[i].label,
                          style: R.mono(13, color: p.fg),
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Style, size and depth for the home clock or the lock clock, live.
Future<void> clockSheet(BuildContext context, {required bool lock}) {
  return showModalBottomSheet(
    context: context,
    backgroundColor: Colors.transparent,
    barrierColor: Colors.transparent,
    isScrollControlled: true,
    constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.62),
    builder: (ctx) => ValueListenableBuilder(
      valueListenable: Store.cfg,
      builder: (ctx, c, _) {
        final p = c.pal;
        final style = lock ? c.lockClockStyle : c.clockStyle;
        final depth = lock ? c.lockDepth : c.depth;
        Widget chip(String label, bool on, VoidCallback tap) => Expanded(
          child: GestureDetector(
            onTap: () {
              HapticFeedback.selectionClick();
              tap();
            },
            child: Container(
              height: 40,
              margin: const EdgeInsets.symmetric(horizontal: 3),
              alignment: Alignment.center,
              decoration: BoxDecoration(
                color: p.primary.withValues(alpha: on ? R.selectedFill : 0.04),
                border: Border.all(color: on ? p.primary : p.muted.withValues(alpha: 0.35)),
                borderRadius: BorderRadius.circular(R.radius),
              ),
              child: Text(
                label,
                style: R.mono(12, color: on ? p.fg : p.muted, w: FontWeight.w700),
              ),
            ),
          ),
        );
        return Padding(
          padding: EdgeInsets.fromLTRB(12, 0, 12, MediaQuery.paddingOf(ctx).bottom + 12),
          child: Panel(
            alpha: 0.94,
            padding: const EdgeInsets.all(14),
            child: SingleChildScrollView(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Eyebrow(lock ? 'lock clock' : 'home clock'),
                  const SizedBox(height: 12),
                  for (var r = 0; r < ClockStyle.values.length; r += 4) ...[
                    if (r > 0) const SizedBox(height: 6),
                    Row(
                      children: [
                        for (final s in ClockStyle.values.skip(r).take(4))
                          chip(
                            s.name,
                            s == style,
                            () => Store.set(lock ? c.copy(lockClockStyle: s) : c.copy(clockStyle: s)),
                          ),
                      ],
                    ),
                  ],
                  const SizedBox(height: 10),
                  Text('FORMAT', style: R.eyebrow(p.muted)),
                  const SizedBox(height: 6),
                  Row(
                    children: [
                      chip('24h', c.hour24, () => Store.set(c.copy(hour24: true))),
                      chip('12h', !c.hour24, () => Store.set(c.copy(hour24: false))),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Row(
                    children: [
                      for (final f in DateFmt.values)
                        chip(
                          f == DateFmt.none ? 'no date' : f.name,
                          f == c.dateFmt,
                          () => Store.set(c.copy(dateFmt: f)),
                        ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Text('COLOUR', style: R.eyebrow(p.muted)),
                  const SizedBox(height: 6),
                  Row(
                    children: [
                      for (final t in ClockTint.values)
                        chip(t.name, t == c.clockTint, () => Store.set(c.copy(clockTint: t))),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Text('SIZE', style: R.eyebrow(p.muted)),
                      Expanded(
                        child: Slider(
                          value: c.clockScale,
                          min: 0.6,
                          max: 1.4,
                          activeColor: p.primary,
                          inactiveColor: p.muted.withValues(alpha: 0.3),
                          onChanged: (v) => Store.cfg.value = c.copy(clockScale: v), // live, saved on release
                          onChangeEnd: (v) => Store.set(c.copy(clockScale: v)),
                        ),
                      ),
                    ],
                  ),
                  Row(
                    children: [
                      Text('TILT', style: R.eyebrow(p.muted)),
                      Expanded(
                        child: Slider(
                          value: c.parallax,
                          max: 1.5,
                          activeColor: p.primary,
                          inactiveColor: p.muted.withValues(alpha: 0.3),
                          onChanged: (v) => Store.cfg.value = c.copy(parallax: v),
                          onChangeEnd: (v) => Store.set(c.copy(parallax: v)),
                        ),
                      ),
                    ],
                  ),
                  Row(
                    children: [
                      chip('depth', depth, () => Store.set(lock ? c.copy(lockDepth: !depth) : c.copy(depth: !depth))),
                      chip('glow', c.clockGlow, () => Store.set(c.copy(clockGlow: !c.clockGlow))),
                      if (lock)
                        chip('widgets deep', c.widgetDepth, () => Store.set(c.copy(widgetDepth: !c.widgetDepth))),
                    ],
                  ),
                  const SizedBox(height: 8),
                  Text(
                    'drag the clock to move it',
                    textAlign: TextAlign.center,
                    style: R.mono(10, color: p.muted),
                  ),
                ],
              ),
            ),
          ),
        );
      },
    ),
  );
}

/// One round tool in the edit bar: kanji over a small label.
class EditTool extends StatelessWidget {
  const EditTool({super.key, required this.glyph, required this.label, required this.onTap, this.strong = false});
  final String glyph, label;
  final VoidCallback onTap;
  final bool strong;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: () {
        HapticFeedback.selectionClick();
        onTap();
      },
      child: Container(
        width: 64,
        padding: const EdgeInsets.symmetric(vertical: 8),
        decoration: strong
            ? BoxDecoration(
                color: p.primary.withValues(alpha: R.selectedFill),
                border: Border.all(color: p.primary),
                borderRadius: BorderRadius.circular(R.radius),
              )
            : null,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Text(glyph, style: R.jp(18, color: p.primary)),
            const SizedBox(height: 4),
            Text(label.toUpperCase(), style: R.eyebrow(strong ? p.fg : p.muted, 0.85)),
          ],
        ),
      ),
    );
  }
}

/// Live clock drag offset in px. Only the clock and its frame translate while
/// dragging; nothing rebuilds until the finger lifts and the new spot is saved.
final clockShift = ValueNotifier<double>(0);

/// Wrap the clock in this so it follows [clockShift].
class Shifted extends StatelessWidget {
  const Shifted({super.key, required this.child});
  final Widget child;
  @override
  Widget build(BuildContext context) => ValueListenableBuilder(
    valueListenable: clockShift,
    child: child,
    builder: (_, v, c) => v == 0 ? c! : Transform.translate(offset: Offset(0, v), child: c),
  );
}

/// Frame over the clock while editing: drag to move, tap for its sheet.
class ClockMover extends StatelessWidget {
  const ClockMover({super.key, required this.top, required this.height, required this.onDone, required this.onTap});
  final double top, height;
  final ValueChanged<double> onDone; // new top as a fraction of screen height
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final h = MediaQuery.sizeOf(context).height;
    final p = Pal.of(context);
    final lo = 0.06 * h - top, hi = max(0.06 * h, 0.78 * h - height) - top;
    return Positioned(
      top: top,
      left: 16,
      right: 16,
      height: height,
      child: GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: onTap,
        onVerticalDragUpdate: (d) => clockShift.value = (clockShift.value + d.delta.dy).clamp(lo, hi),
        onVerticalDragEnd: (_) {
          onDone((top + clockShift.value) / h);
          clockShift.value = 0;
        },
        child: Shifted(
          child: DecoratedBox(
            decoration: BoxDecoration(
              border: Border.all(color: p.primary.withValues(alpha: 0.55)),
              borderRadius: BorderRadius.circular(R.radius + 4),
            ),
          ),
        ),
      ),
    );
  }
}
