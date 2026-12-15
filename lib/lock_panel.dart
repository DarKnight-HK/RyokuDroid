import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'theme.dart';
import 'widgets.dart';

/// The quick panel pulled down on the lock screen. Deliberately small: a phone
/// in someone else's hand may light the torch or dim the screen, nothing more.
/// No notifications, no network toggles (they would take a stolen phone off
/// Find My Device), nothing that opens a screen or an app, no tile editing.
/// The native side enforces the same list (RyokuApp.lockMayCall): this widget
/// only draws what that allows.
class LockPanel extends StatefulWidget {
  const LockPanel({super.key, required this.onClose, required this.onDrag, required this.onDragEnd});
  final VoidCallback onClose;
  final void Function(double dy) onDrag;
  final void Function(double velocity) onDragEnd;

  @override
  State<LockPanel> createState() => LockPanelState();
}

class LockPanelState extends State<LockPanel> {
  Map<String, bool> states = const {};
  bool dnd = false;
  bool access = false;
  double bright = 0.5;
  bool canBright = false;
  bool autoBright = false;

  /// Fresh state every time it comes down: the torch may have been switched elsewhere.
  Future<void> open() async {
    try {
      final r = await Future.wait([Native.states(), Native.brightness(), Native.notifAccess()]);
      states = r[0] as Map<String, bool>;
      final b = r[1] as ({double v, bool can, bool auto});
      bright = b.v;
      canBright = b.can;
      autoBright = b.auto;
      access = r[2] as bool;
      if (access) dnd = (await Native.notifs()).$3;
    } catch (_) {}
    if (mounted) setState(() {});
  }

  bool st(String k) => states[k] ?? false;

  Future<void> _set(String k, Future<bool> Function(bool) f) async {
    HapticFeedback.selectionClick();
    final on = !st(k);
    if (await f(on)) setState(() => states = {...states, k: on});
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final tiles = <Widget>[
      _tile(p, '󰛨', 'torch', st('torch'), () => _set('torch', Native.torch)),
      if (access)
        _tile(p, '󰂛', 'dnd', dnd, () {
          HapticFeedback.selectionClick();
          Native.dnd(!dnd);
          setState(() => dnd = !dnd);
        }),
      _tile(p, '󰑵', 'rotate', st('rotate'), () => _set('rotate', Native.rotate)),
      // only with the secure-settings grant: the stock-tile fallback is not allowed here
      if (st('secure')) _tile(p, '󰖔', 'night', st('night'), () => _set('night', Native.night)),
    ];
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onVerticalDragUpdate: (d) => widget.onDrag(d.delta.dy),
      onVerticalDragEnd: (d) => widget.onDragEnd(d.primaryVelocity ?? 0),
      child: Container(
        color: p.bg.withValues(alpha: 0.94),
        padding: EdgeInsets.fromLTRB(12, safeTop(context) + 16, 12, 10),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(children: [for (final t in tiles) Expanded(child: t)]),
            if (canBright) ...[const SizedBox(height: 10), _brightness(p)],
            const SizedBox(height: 10),
            Text('Unlock for more', textAlign: TextAlign.center, style: R.caption(p.muted, 0.8)),
            GestureDetector(
              behavior: HitTestBehavior.opaque,
              onTap: widget.onClose,
              child: Padding(
                padding: const EdgeInsets.only(top: 10, bottom: 2),
                child: Center(child: Container(width: 44, height: 3, color: p.muted.withValues(alpha: 0.6))),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _tile(Pal p, String glyph, String label, bool on, VoidCallback tap) => GestureDetector(
    onTap: tap,
    child: Container(
      height: 64,
      margin: const EdgeInsets.symmetric(horizontal: 3),
      decoration: BoxDecoration(
        color: on ? p.primary.withValues(alpha: 0.85) : p.bg.withValues(alpha: 0.55),
        border: Border.all(color: on ? p.primary : p.muted.withValues(alpha: 0.25)),
        borderRadius: BorderRadius.circular(R.radius),
      ),
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Text(glyph, style: R.mono(18, color: on ? p.bg : p.fg)),
          const SizedBox(height: 4),
          Text(R.label(label), maxLines: 1, overflow: TextOverflow.fade, softWrap: false, style: R.caption(on ? p.bg : p.muted, 0.8)),
        ],
      ),
    ),
  );

  /// Only shown when brightness may already be written: asking for the
  /// permission opens a settings screen, which has no place on the lock.
  Widget _brightness(Pal p) => Panel(
    alpha: 0.55,
    padding: const EdgeInsets.fromLTRB(14, 6, 14, 6),
    child: Row(
      children: [
        Text('󰃟', style: R.mono(16, color: p.primary)),
        Expanded(
          child: SliderTheme(
            data: SliderThemeData(
              trackHeight: 2,
              activeTrackColor: p.primary,
              inactiveTrackColor: p.muted.withValues(alpha: 0.3),
              thumbColor: p.primary,
              overlayShape: SliderComponentShape.noOverlay,
              thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 7),
            ),
            child: Slider(
              value: bright.clamp(0, 1),
              onChanged: (v) {
                setState(() => bright = v);
                Native.setBrightness(v);
              },
            ),
          ),
        ),
        GestureDetector(
          behavior: HitTestBehavior.opaque,
          onTap: () async {
            HapticFeedback.selectionClick();
            final on = !autoBright;
            if (await Native.setAutoBrightness(on)) setState(() => autoBright = on);
          },
          child: Container(
            margin: const EdgeInsets.only(left: 6),
            width: 30,
            height: 30,
            alignment: Alignment.center,
            decoration: BoxDecoration(shape: BoxShape.circle, color: autoBright ? p.primary : p.muted.withValues(alpha: 0.18)),
            child: Text('A', style: R.mono(12, color: autoBright ? p.bg : p.fg, w: FontWeight.w700)),
          ),
        ),
      ],
    ),
  );
}
