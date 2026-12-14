import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// 件 — the widgets that sit on the lock and the home screen, how each one
/// looks, and the sheets that edit them. Both screens share all of it.

/// Data the widgets show, refreshed by whichever screen is up.
class Live {
  static final battery = ValueNotifier<(int, bool)>((0, false));
  static final alarm = ValueNotifier<int?>(null);

  static Future<void> refresh() async {
    battery.value = await Native.battery();
    alarm.value = await Native.nextAlarm();
  }
}

const widgetNames = {
  'clock': 'Clock',
  'seal': 'Seal',
  'date': 'Date',
  'battery': 'Battery',
  'text': 'Text',
  'alarm': 'Next alarm',
  'calendar': 'Calendar',
  'progress': 'Day & year',
  'hint': 'Unlock hint',
};

/// Text a "text" widget shows; home and lock each keep their own.
String widgetText(Cfg c, {required bool home}) =>
    ((c.styles(home: home)['text'] as Map?)?['t'] as String?) ?? c.lockText;

/// Palette for one widget: its tint replaces fg (and primary for "accent").
Pal widgetPal(Cfg cfg, String id, {required bool home}) {
  final p = cfg.pal;
  return switch (cfg.wTint(id, home: home)) {
    'accent' => Pal(bg: p.bg, fg: p.primary, primary: p.primary, gold: p.gold, muted: p.muted, urgent: p.urgent),
    'light' => Pal(
      bg: p.bg,
      fg: const Color(0xFFF5F5F5),
      primary: const Color(0xFFF5F5F5),
      gold: p.gold,
      muted: const Color(0xFFCFCFCF),
      urgent: p.urgent,
    ),
    'gold' => Pal(bg: p.bg, fg: p.gold, primary: p.gold, gold: p.gold, muted: p.muted, urgent: p.urgent),
    _ => p,
  };
}

/// One widget as drawn, the box exactly its content: card or bare, tint, size.
class WidgetFace extends StatelessWidget {
  const WidgetFace({super.key, required this.id, required this.cfg, required this.home, this.scale, this.stretch, this.lum, this.dateLum});
  final String id;
  final Cfg cfg;
  final bool home;
  final double? scale; // live size while pinching; else the saved one
  final Offset? stretch; // live width/height stretch while pulling an edge
  final double? lum; // how bright the wallpaper is behind it: bare faces turn to dark ink
  final double? dateLum; // clock only: behind its date line

  @override
  Widget build(BuildContext context) {
    final st = stretch ?? cfg.wStretch(id, home: home);
    final face = _face(context);
    return st == const Offset(1, 1) ? face : Stretched(sx: st.dx, sy: st.dy, child: face);
  }

  Widget _face(BuildContext context) {
    final s = scale ?? cfg.wScale(id, home: home);
    if (id == 'clock') {
      final style = home ? cfg.clockStyle : cfg.lockClockStyle;
      return BigClock(style: style, scale: cfg.clockScale * s, opts: cfg.styles(home: home)['clock'] as Map?, lum: lum, dateLum: dateLum);
    }
    final card = cfg.wCard(id, home: home);
    // a card brings its own dark ground; bare text takes the wallpaper's
    final tp = card && id != 'seal' ? widgetPal(cfg, id, home: home) : widgetPal(cfg, id, home: home).inkFor(lum);
    if (id == 'seal') return Scaled(scale: s, child: Seal(size: 34, color: tp.primary));
    final body = _content(tp);
    if (body == null) return const SizedBox.shrink();
    final pad = EdgeInsets.symmetric(horizontal: 12, vertical: id == 'calendar' ? 10 : 8);
    return Scaled(
      scale: s,
      child: PalScope(
        pal: tp,
        child: card
            ? Panel(alpha: 0.45, padding: pad, child: body)
            : Padding(padding: pad, child: body),
      ),
    );
  }

  Widget? _content(Pal p) => switch (id) {
    'date' => ValueListenableBuilder(valueListenable: Clock.now, builder: (_, n, _) => Eyebrow(dateLine(n), s: 1.2)),
    'battery' => ValueListenableBuilder(
      valueListenable: Live.battery,
      builder: (_, b, _) => BatteryMeter(level: b.$1, charging: b.$2),
    ),
    'text' => Text(
      widgetText(cfg, home: home),
      textAlign: TextAlign.center,
      style: R.mono(13, color: p.fg).copyWith(fontFamilyFallback: const ['Jp', 'sans-serif']),
    ),
    'alarm' => ValueListenableBuilder(
      valueListenable: Live.alarm,
      builder: (_, a, _) => Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text('󰀠', style: R.mono(14, color: p.primary)),
          const SizedBox(width: 8),
          Text(_alarmText(a), style: R.mono(13, color: p.fg)),
        ],
      ),
    ),
    'calendar' => ValueListenableBuilder(valueListenable: Clock.now, builder: (_, n, _) => MonthGrid(now: n)),
    'progress' => ValueListenableBuilder(valueListenable: Clock.now, builder: (_, n, _) => DayProgress(now: n)),
    _ => null,
  };

  String _alarmText(int? alarm) {
    if (alarm == null) return 'no alarm';
    final t = DateTime.fromMillisecondsSinceEpoch(alarm);
    return '${weekdayEn[t.weekday - 1].toLowerCase()} ${hhmm(t)}${cfg.hour24 ? '' : (t.hour < 12 ? ' am' : ' pm')}';
  }
}

// ------------------------------------------------------------------ sheets

/// A sheet that leaves the screen behind it visible and live.
Future<T?> liveSheet<T>(BuildContext context, Widget Function(BuildContext, Cfg) body) {
  return showModalBottomSheet<T>(
    context: context,
    backgroundColor: Colors.transparent,
    barrierColor: Colors.black.withValues(alpha: 0.08),
    isScrollControlled: true,
    constraints: BoxConstraints(maxHeight: MediaQuery.sizeOf(context).height * 0.6),
    builder: (ctx) => ValueListenableBuilder(
      valueListenable: Store.cfg,
      builder: (ctx, c, _) => Padding(
        padding: EdgeInsets.fromLTRB(10, 0, 10, MediaQuery.paddingOf(ctx).bottom + 10),
        child: Container(
          decoration: BoxDecoration(
            color: Color.alphaBlend(c.pal.fg.withValues(alpha: 0.05), c.pal.bg),
            borderRadius: BorderRadius.circular(28),
          ),
          padding: const EdgeInsets.fromLTRB(18, 10, 18, 16),
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Center(
                  child: Container(
                    width: 36,
                    height: 4,
                    margin: const EdgeInsets.only(bottom: 12),
                    decoration: BoxDecoration(
                      color: c.pal.muted.withValues(alpha: 0.5),
                      borderRadius: BorderRadius.circular(2),
                    ),
                  ),
                ),
                body(ctx, c),
              ],
            ),
          ),
        ),
      ),
    ),
  );
}

Widget sheetTitle(String t, Pal p) => Padding(
  padding: const EdgeInsets.only(bottom: 14),
  child: Text(t, textAlign: TextAlign.center, style: R.sans(17, p.fg, w: FontWeight.w600)),
);

Widget sheetLabel(String t, Pal p) => Padding(
  padding: const EdgeInsets.only(top: 14, bottom: 8),
  child: Text(t, style: R.sans(13, p.muted, w: FontWeight.w600)),
);

/// Segmented control, iOS-like: one rounded track, the chosen one lifted.
class Seg<T> extends StatelessWidget {
  const Seg({super.key, required this.items, required this.value, required this.onPick});
  final Map<T, String> items;
  final T value;
  final ValueChanged<T> onPick;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    return Container(
      height: 38,
      padding: const EdgeInsets.all(3),
      decoration: BoxDecoration(color: p.fg.withValues(alpha: 0.08), borderRadius: BorderRadius.circular(12)),
      child: Row(
        children: [
          for (final e in items.entries)
            Expanded(
              child: GestureDetector(
                behavior: HitTestBehavior.opaque,
                onTap: () {
                  HapticFeedback.selectionClick();
                  onPick(e.key);
                },
                child: AnimatedContainer(
                  duration: const Duration(milliseconds: 180),
                  curve: Curves.easeOutCubic,
                  alignment: Alignment.center,
                  decoration: BoxDecoration(
                    color: e.key == value ? p.primary.withValues(alpha: 0.9) : Colors.transparent,
                    borderRadius: BorderRadius.circular(9),
                  ),
                  child: Text(
                    e.value,
                    style: R.sans(13, e.key == value ? p.bg : p.fg, w: FontWeight.w600),
                  ),
                ),
              ),
            ),
        ],
      ),
    );
  }
}

/// Colour dots; "auto" is drawn half and half, the two-tone palette.
class Swatches extends StatelessWidget {
  const Swatches({super.key, required this.value, required this.onPick});
  final String value; // auto | light | accent | gold
  final ValueChanged<String> onPick;

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final colors = {
      'auto': [p.fg, p.primary],
      'light': [const Color(0xFFF5F5F5)],
      'accent': [p.primary],
      'gold': [p.gold],
    };
    return Row(
      mainAxisAlignment: MainAxisAlignment.spaceEvenly,
      children: [
        for (final e in colors.entries)
          GestureDetector(
            onTap: () {
              HapticFeedback.selectionClick();
              onPick(e.key);
            },
            child: Column(
              children: [
                AnimatedContainer(
                  duration: const Duration(milliseconds: 160),
                  width: 44,
                  height: 44,
                  padding: const EdgeInsets.all(3),
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    border: Border.all(color: e.key == value ? p.fg : Colors.transparent, width: 2),
                  ),
                  child: ClipOval(
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [for (final c in e.value) Expanded(child: ColoredBox(color: c))],
                    ),
                  ),
                ),
                const SizedBox(height: 4),
                Text(e.key, style: R.sans(11.5, e.key == value ? p.fg : p.muted)),
              ],
            ),
          ),
      ],
    );
  }
}

Widget sheetRow(Pal p, IconData icon, String label, VoidCallback onTap, {bool danger = false}) => InkWell(
  borderRadius: BorderRadius.circular(14),
  onTap: onTap,
  child: Padding(
    padding: const EdgeInsets.symmetric(vertical: 13, horizontal: 4),
    child: Row(
      children: [
        Icon(icon, size: 20, color: danger ? const Color(0xFFFF6B6B) : p.primary),
        const SizedBox(width: 14),
        Text(label, style: R.sans(15, danger ? const Color(0xFFFF6B6B) : p.fg)),
      ],
    ),
  ),
);

/// Options for one widget, applied live: style, colour, size, its text.
Future<void> widgetSheet(
  BuildContext context,
  String id, {
  required bool home,
  required VoidCallback onRemove,
  VoidCallback? onUnplace,
}) {
  return liveSheet(context, (ctx, c) {
    final p = c.pal;
    void put(String k, Object v) => Store.set(Store.cfg.value.withStyle(id, k, v, home: home));
    return PalScope(
      pal: p,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          sheetTitle(widgetNames[id] ?? id, p),
          if (id != 'seal') ...[
            Seg<bool>(
              items: const {true: 'Card', false: 'Bare'},
              value: c.wCard(id, home: home),
              onPick: (v) => put('card', v),
            ),
          ],
          sheetLabel('Colour', p),
          Swatches(value: c.wTint(id, home: home), onPick: (v) => put('tint', v)),
          sheetLabel('Size', p),
          SliderTheme(
            data: SliderTheme.of(ctx).copyWith(trackHeight: 6),
            child: Slider(
              value: c.wScale(id, home: home).clamp(0.5, 2.5),
              min: 0.5,
              max: 2.5,
              activeColor: p.primary,
              inactiveColor: p.muted.withValues(alpha: 0.25),
              onChanged: (v) => Store.cfg.value = Store.cfg.value.withStyle(id, 's', v, home: home),
              onChangeEnd: (v) => put('s', v),
            ),
          ),
          if (c.wStretch(id, home: home) != const Offset(1, 1))
            sheetRow(p, Icons.aspect_ratio, 'Reset width and height', () {
              Store.set(Store.cfg.value.withStretch(id, const Offset(1, 1), home: home));
            }),
          const SizedBox(height: 6),
          if (id == 'text')
            sheetRow(p, Icons.edit_outlined, 'Edit text', () async {
              final t = await editText(ctx, widgetText(Store.cfg.value, home: home));
              if (t != null) put('t', t);
            }),
          if (onUnplace != null) sheetRow(p, Icons.vertical_align_center, 'Back in line under the clock', () {
            Navigator.pop(ctx);
            onUnplace();
          }),
          sheetRow(p, Icons.remove_circle_outline, 'Remove widget', () {
            Navigator.pop(ctx);
            onRemove();
          }, danger: true),
        ],
      ),
    );
  });
}

Future<String?> editText(BuildContext context, String now) async {
  final ctl = TextEditingController(text: now);
  final p = Store.cfg.value.pal;
  final v = await showDialog<String>(
    context: context,
    builder: (ctx) => AlertDialog(
      backgroundColor: p.bg,
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
      title: Text('Text', style: R.sans(17, p.fg, w: FontWeight.w600)),
      content: TextField(
        controller: ctl,
        autofocus: true,
        style: R.mono(14, color: p.fg).copyWith(fontFamilyFallback: const ['Jp']),
        cursorColor: p.primary,
        onSubmitted: (s) => Navigator.pop(ctx, s),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(ctx),
          child: Text('Cancel', style: R.sans(14, p.muted)),
        ),
        TextButton(
          onPressed: () => Navigator.pop(ctx, ctl.text),
          child: Text('Save', style: R.sans(14, p.primary, w: FontWeight.w600)),
        ),
      ],
    ),
  );
  ctl.dispose();
  return v;
}

/// Gallery of widgets that aren't placed yet, each shown live. Resolves to the picked id.
Future<String?> widgetGallery(BuildContext context, {required bool home, Widget? footer}) {
  return liveSheet<String>(context, (ctx, c) {
    final p = c.pal;
    final have = home ? c.homeWidgets : c.lockWidgets;
    final ids = (home ? homeWidgetIds : lockWidgetIds).where((i) => i != 'hint' && !have.contains(i)).toList();
    return PalScope(
      pal: p,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          sheetTitle('Add widgets', p),
          if (ids.isEmpty)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 24),
              child: Text(
                'Every widget is already on the screen.',
                textAlign: TextAlign.center,
                style: R.sans(14, p.muted),
              ),
            )
          else
            GridView.count(
              shrinkWrap: true,
              physics: const NeverScrollableScrollPhysics(),
              crossAxisCount: 2,
              mainAxisSpacing: 10,
              crossAxisSpacing: 10,
              childAspectRatio: 1.25,
              children: [
                for (final id in ids)
                  GestureDetector(
                    onTap: () {
                      HapticFeedback.selectionClick();
                      Navigator.pop(ctx, id);
                    },
                    child: Container(
                      decoration: BoxDecoration(
                        color: p.fg.withValues(alpha: 0.06),
                        borderRadius: BorderRadius.circular(20),
                      ),
                      padding: const EdgeInsets.fromLTRB(10, 12, 10, 10),
                      child: Column(
                        children: [
                          Expanded(
                            child: IgnorePointer(
                              child: FittedBox(
                                fit: BoxFit.scaleDown,
                                child: WidgetFace(id: id, cfg: c, home: home, scale: id == 'clock' ? 0.45 : 1),
                              ),
                            ),
                          ),
                          const SizedBox(height: 8),
                          Text(widgetNames[id] ?? id, style: R.sans(13, p.fg, w: FontWeight.w600)),
                        ],
                      ),
                    ),
                  ),
              ],
            ),
          ?footer,
        ],
      ),
    );
  });
}
