import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'faces.dart';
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

/// Style, colour, size and depth for the home clock or the lock clock, live:
/// every style is shown as itself, the screen stays visible above the sheet.
Future<void> clockSheet(BuildContext context, {required bool lock}) {
  return liveSheet(context, (ctx, c) {
    final p = c.pal;
    final style = lock ? c.lockClockStyle : c.clockStyle;
    final depth = lock ? c.lockDepth : c.depth;
    Widget toggle(String label, bool on, ValueChanged<bool> set) => Row(
      children: [
        Expanded(child: Text(label, style: R.sans(14.5, p.fg))),
        Switch(
          value: on,
          activeThumbColor: p.bg,
          activeTrackColor: p.primary,
          onChanged: (v) {
            HapticFeedback.selectionClick();
            set(v);
          },
        ),
      ],
    );
    return PalScope(
      pal: p,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          sheetTitle('Clock', p),
          GridView.count(
            shrinkWrap: true,
            physics: const NeverScrollableScrollPhysics(),
            crossAxisCount: 4,
            mainAxisSpacing: 8,
            crossAxisSpacing: 8,
            childAspectRatio: 0.95,
            children: [
              for (final s in ClockStyle.values)
                GestureDetector(
                  onTap: () {
                    HapticFeedback.selectionClick();
                    Store.set(lock ? c.copy(lockClockStyle: s) : c.copy(clockStyle: s));
                  },
                  child: AnimatedContainer(
                    duration: const Duration(milliseconds: 160),
                    padding: const EdgeInsets.fromLTRB(6, 8, 6, 6),
                    decoration: BoxDecoration(
                      color: p.fg.withValues(alpha: s == style ? 0.12 : 0.05),
                      borderRadius: BorderRadius.circular(16),
                      border: Border.all(color: s == style ? p.primary : Colors.transparent, width: 2),
                    ),
                    child: Column(
                      children: [
                        Expanded(
                          child: IgnorePointer(
                            child: FittedBox(
                              fit: BoxFit.scaleDown,
                              child: BigClock(style: s, scale: 0.42, date: false, opts: c.styles(home: !lock)['clock'] as Map?),
                            ),
                          ),
                        ),
                        const SizedBox(height: 4),
                        Text(s.name, style: R.sans(11, s == style ? p.fg : p.muted, w: FontWeight.w600)),
                      ],
                    ),
                  ),
                ),
            ],
          ),
          if (style == ClockStyle.glass) ...[
            const SizedBox(height: 14),
            Builder(
              builder: (_) {
                final look = GlassLook.of(c.styles(home: !lock)['clock'] as Map?);
                void put(String k, Object v) => Store.set(Store.cfg.value.withStyle('clock', k, v, home: !lock));
                void live(String k, Object v) => Store.cfg.value = Store.cfg.value.withStyle('clock', k, v, home: !lock);
                return Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Seg<bool>(items: const {true: 'Glass', false: 'Solid'}, value: look.glass, onPick: (v) => put('glass', v)),
                    sheetLabel('Weight', p),
                    Slider(
                      value: look.weight.clamp(200, 700),
                      min: 200,
                      max: 700,
                      activeColor: p.primary,
                      inactiveColor: p.muted.withValues(alpha: 0.25),
                      onChanged: (v) => live('wght', v),
                      onChangeEnd: (v) => put('wght', v),
                    ),
                    if (look.glass) ...[
                      sheetLabel('Transparency', p),
                      Slider(
                        value: look.clear.clamp(0, 1),
                        activeColor: p.primary,
                        inactiveColor: p.muted.withValues(alpha: 0.25),
                        onChanged: (v) => live('clear', v),
                        onChangeEnd: (v) => put('clear', v),
                      ),
                    ],
                  ],
                );
              },
            ),
          ],
          sheetLabel('Colour', p),
          Swatches(value: c.clockTint.name, onPick: (v) => Store.set(c.copy(clockTint: ClockTint.values.byName(v)))),
          sheetLabel('Size', p),
          Slider(
            value: c.clockScale.clamp(0.6, 1.4),
            min: 0.6,
            max: 1.4,
            activeColor: p.primary,
            inactiveColor: p.muted.withValues(alpha: 0.25),
            onChanged: (v) => Store.cfg.value = c.copy(clockScale: v), // live, saved on release
            onChangeEnd: (v) => Store.set(c.copy(clockScale: v)),
          ),
          if (c.wStretch('clock', home: !lock) != const Offset(1, 1))
            sheetRow(p, Icons.aspect_ratio, 'Reset width and height', () {
              Store.set(Store.cfg.value.withStretch('clock', const Offset(1, 1), home: !lock));
            }),
          sheetLabel('Time', p),
          Seg<bool>(
            items: const {true: '24-hour', false: '12-hour'},
            value: c.hour24,
            onPick: (v) => Store.set(c.copy(hour24: v)),
          ),
          sheetLabel('Date', p),
          Seg<DateFmt>(
            items: const {
              DateFmt.none: 'Off',
              DateFmt.short: 'Short',
              DateFmt.long: 'Long',
              DateFmt.numeric: '12.03',
              DateFmt.kanji: '日付',
            },
            value: c.dateFmt,
            onPick: (v) => Store.set(c.copy(dateFmt: v)),
          ),
          const SizedBox(height: 8),
          sheetLabel('Depth effect', p),
          Seg<int>(
            items: const {0: 'Off', 1: 'Auto', 2: 'Always'},
            value: !depth ? 0 : (c.clockAlwaysBehind(home: !lock) ? 2 : 1),
            onPick: (v) {
              var n = lock ? c.copy(lockDepth: v > 0) : c.copy(depth: v > 0);
              n = n.withStyle('clock', 'behind', v == 2, home: !lock);
              Store.set(n);
            },
          ),
          Padding(
            padding: const EdgeInsets.only(top: 6, bottom: 4),
            child: Text(
              switch (!depth ? 0 : (c.clockAlwaysBehind(home: !lock) ? 2 : 1)) {
                0 => 'The clock is always drawn on top.',
                1 => 'Behind the subject while the time stays readable, else in front.',
                _ => 'Always behind the subject, even where it hides the digits.',
              },
              style: R.sans(12.5, p.muted),
            ),
          ),
          toggle('Glow', c.clockGlow, (v) => Store.set(c.copy(clockGlow: v))),
          if (lock) toggle('Widgets behind the subject too', c.widgetDepth, (v) => Store.set(c.copy(widgetDepth: v))),
          sheetLabel('Tilt', p),
          Slider(
            value: c.parallax.clamp(0, 1.5),
            max: 1.5,
            activeColor: p.primary,
            inactiveColor: p.muted.withValues(alpha: 0.25),
            onChanged: (v) => Store.cfg.value = c.copy(parallax: v),
            onChangeEnd: (v) => Store.set(c.copy(parallax: v)),
          ),
        ],
      ),
    );
  });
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
        constraints: const BoxConstraints(maxWidth: 64),
        margin: const EdgeInsets.symmetric(horizontal: 2),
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
            R.look.kanji || !kanjiIcons.containsKey(glyph)
                ? Text(glyph, style: R.jp(18, color: p.primary))
                : Icon(kanjiIcons[glyph], size: 22, color: strong ? p.fg : p.primary),
            const SizedBox(height: 4),
            FittedBox(
              fit: BoxFit.scaleDown,
              child: Text(
                R.look.mono ? label.toUpperCase() : label[0].toUpperCase() + label.substring(1),
                maxLines: 1,
                style: R.look.mono
                    ? R.eyebrow(strong ? p.fg : p.muted, 0.85)
                    : R.sans(11.5, strong ? p.fg : p.muted, w: FontWeight.w500),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
