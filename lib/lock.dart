import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// Runs in its own pre-warmed engine (lockMain). Widgets are drawn in the
/// order the user set; the clock can sit behind the depth cutout.
class LockScreen extends StatefulWidget {
  const LockScreen({super.key});
  @override
  State<LockScreen> createState() => _LockScreenState();
}

class _LockScreenState extends State<LockScreen> with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  final battery = ValueNotifier<(int, bool)>((0, false));
  bool live = false; // nothing decoded until the lock is actually raised
  late final AnimationController drag = AnimationController(vsync: this, duration: const Duration(milliseconds: 220));

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    Native.on('shown', _shown);
    Native.on('reset', () => drag.animateTo(0, curve: Curves.easeOutCubic));
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    drag.dispose();
    super.dispose();
  }

  Future<void> _shown() async {
    drag.value = 0;
    await Store.load();
    if (mounted) setState(() => live = true); // pick up edits made in the home engine
    Clock.start();
    Parallax.start();
    battery.value = await Native.battery();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (s == AppLifecycleState.paused || s == AppLifecycleState.hidden) {
      Clock.stop();
      Parallax.stop();
      if (mounted) setState(() => live = false);
      // hidden lock engine keeps no decoded images; re-decode on show is ~30ms
      PaintingBinding.instance.imageCache
        ..clear()
        ..clearLiveImages();
    }
  }

  void _release(double velocity, double height) {
    if (drag.value > 0.35 || velocity < -600) {
      HapticFeedback.lightImpact();
      drag.forward();
      Native.unlock();
    } else {
      drag.reverse();
    }
  }

  @override
  Widget build(BuildContext context) {
    final size = MediaQuery.sizeOf(context);
    final pad = MediaQuery.paddingOf(context);

    return PopScope(
      canPop: false,
      child: Scaffold(
        body: ValueListenableBuilder(
          valueListenable: Store.cfg,
          builder: (context, cfg, _) {
            final p = cfg.pal;
            if (!live) return ColoredBox(color: p.bg);
            final w = cfg.lockWidgets;
            final clockBehind =
                cfg.lockDepth &&
                w.contains('clock') &&
                !cfg.clockBuried(cfg.clockY, clockHeight(cfg.lockClockStyle, cfg.clockScale) / size.height);
            final fade = ReverseAnimation(drag);
            final clockTop = size.height * cfg.clockY;
            final clockH = w.contains('clock') ? clockHeight(cfg.lockClockStyle, cfg.clockScale) : 0.0;
            final ci = w.indexOf('clock');
            final body = w.where((id) => id != 'hint' && id != 'clock').toList();
            final before = ci < 0 ? <String>[] : w.take(ci).where(body.contains).toList();
            final after = body.where((id) => !before.contains(id)).toList();

            Widget item(String id) => switch (id) {
              'seal' => Padding(
                padding: const EdgeInsets.only(bottom: 10),
                child: Seal(size: 34, color: p.primary),
              ),
              'clock' => BigClock(style: cfg.lockClockStyle, scale: cfg.clockScale),
              'date' => Padding(
                padding: const EdgeInsets.only(top: 14),
                child: Panel(
                  alpha: 0.45,
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                  child: ValueListenableBuilder(
                    valueListenable: Clock.now,
                    builder: (_, n, _) => Eyebrow(dateLine(n), s: 1.2),
                  ),
                ),
              ),
              'battery' => Padding(
                padding: const EdgeInsets.only(top: 14),
                child: Panel(
                  alpha: 0.45,
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                  child: ValueListenableBuilder(
                    valueListenable: battery,
                    builder: (_, b, _) => BatteryMeter(level: b.$1, charging: b.$2),
                  ),
                ),
              ),
              'text' => Padding(
                padding: const EdgeInsets.only(top: 18),
                child: Panel(
                  alpha: 0.45,
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  child: Text(
                    cfg.lockText,
                    textAlign: TextAlign.center,
                    style: R.mono(13, color: p.fg).copyWith(fontFamilyFallback: const ['Jp', 'sans-serif']),
                  ),
                ),
              ),
              _ => const SizedBox.shrink(),
            };

            return GestureDetector(
              behavior: HitTestBehavior.opaque,
              onVerticalDragUpdate: (d) => drag.value = (drag.value - d.delta.dy / (size.height * 0.5)).clamp(0, 1),
              onVerticalDragEnd: (d) => _release(d.primaryVelocity ?? 0, size.height),
              child: Stack(
                children: [
                  Positioned.fill(
                    child: DepthScene(
                      cfg: cfg,
                      depth: cfg.lockDepth,
                      middle: clockBehind
                          ? Stack(
                              children: [
                                Positioned(
                                  top: clockTop,
                                  left: 0,
                                  right: 0,
                                  child: FadeTransition(
                                    opacity: fade,
                                    child: RepaintBoundary(
                                      child: BigClock(style: cfg.lockClockStyle, scale: cfg.clockScale),
                                    ),
                                  ),
                                ),
                              ],
                            )
                          : null,
                    ),
                  ),
                  Positioned.fill(
                    child: FadeTransition(
                      opacity: fade,
                      child: SlideTransition(
                        position: Tween(begin: Offset.zero, end: const Offset(0, -0.12)).animate(drag),
                        child: Stack(
                          children: [
                            // widgets ordered before the clock stack upward from its top edge,
                            // the rest flow down from its bottom edge, so nothing collides
                            Positioned(
                              left: 20,
                              right: 20,
                              top: safeTop(context) + 4,
                              height: (clockTop - safeTop(context) - 12).clamp(0, size.height),
                              child: Column(
                                mainAxisAlignment: MainAxisAlignment.end,
                                children: [for (final id in before) item(id)],
                              ),
                            ),
                            if (!clockBehind && w.contains('clock'))
                              Positioned(left: 0, right: 0, top: clockTop, child: item('clock')),
                            Positioned(
                              left: 20,
                              right: 20,
                              top: clockTop + clockH + 4,
                              child: Column(children: [for (final id in after) item(id)]),
                            ),
                            if (w.contains('hint'))
                              Positioned(
                                left: 0,
                                right: 0,
                                bottom: pad.bottom + 22,
                                child: Column(
                                  children: [
                                    Text('↑', style: R.mono(16, color: p.primary)),
                                    const SizedBox(height: 6),
                                    Text(
                                      'SWIPE · 解錠',
                                      style: R.eyebrow(p.muted).copyWith(fontFamilyFallback: const ['Jp']),
                                    ),
                                  ],
                                ),
                              ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ],
              ),
            );
          },
        ),
      ),
    );
  }
}
