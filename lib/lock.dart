import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'edit.dart';
import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'walls.dart';
import 'widgets.dart';

/// Runs in its own pre-warmed engine (lockMain). Widgets are drawn in the
/// order the user set; the clock can sit behind the depth cutout.
class LockScreen extends StatefulWidget {
  const LockScreen({super.key, this.editing = false});

  /// Opened from home's edit mode: tap or drag anything to change it.
  final bool editing;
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
    if (widget.editing) {
      live = true;
      Native.battery().then((b) => battery.value = b);
      return;
    }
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
    if (widget.editing) return;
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
      canPop: widget.editing,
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
                !cfg.clockBuried(cfg.lockClockY, clockHeight(cfg.lockClockStyle, cfg.clockScale) / size.height);
            final fade = ReverseAnimation(drag);
            final clockTop = size.height * cfg.lockClockY;
            final clockH = w.contains('clock') ? clockHeight(cfg.lockClockStyle, cfg.clockScale) : 0.0;
            final ci = w.indexOf('clock');
            final body = w.where((id) => id != 'hint' && id != 'clock').toList();
            final before = ci < 0 ? <String>[] : w.take(ci).where(body.contains).toList();
            final after = body.where((id) => !before.contains(id)).toList();

            Widget item(String id) =>
                widget.editing && id != 'clock' ? _editBox(id, p, _item(id, cfg, p)) : _item(id, cfg, p);
            return _scene(context, cfg, p, size, pad, w, clockBehind, fade, clockTop, clockH, before, after, item);
          },
        ),
      ),
    );
  }

  Widget _item(String id, Cfg cfg, Pal p) => switch (id) {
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
        child: ValueListenableBuilder(valueListenable: Clock.now, builder: (_, n, _) => Eyebrow(dateLine(n), s: 1.2)),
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

  Widget _scene(
    BuildContext context,
    Cfg cfg,
    Pal p,
    Size size,
    EdgeInsets pad,
    List<String> w,
    bool clockBehind,
    Animation<double> fade,
    double clockTop,
    double clockH,
    List<String> before,
    List<String> after,
    Widget Function(String) item,
  ) {
    // widgets ordered before the clock stack upward from its top edge,
    // the rest flow down from its bottom edge, so nothing collides
    final cols = <Widget>[
      Positioned(
        left: 20,
        right: 20,
        top: safeTop(context) + 4,
        height: (clockTop - safeTop(context) - 12).clamp(0, size.height),
        child: Column(mainAxisAlignment: MainAxisAlignment.end, children: [for (final id in before) item(id)]),
      ),
      Positioned(
        left: 20,
        right: 20,
        top: clockTop + clockH + 4,
        child: Column(children: [for (final id in after) item(id)]),
      ),
    ];
    // "widgets deep": they sit behind the subject too (not while editing: taps must reach them)
    final deep = cfg.widgetDepth && cfg.lockDepth && !widget.editing;
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onVerticalDragUpdate: widget.editing
          ? null
          : (d) => drag.value = (drag.value - d.delta.dy / (size.height * 0.5)).clamp(0, 1),
      onVerticalDragEnd: widget.editing ? null : (d) => _release(d.primaryVelocity ?? 0, size.height),
      child: Stack(
        children: [
          Positioned.fill(
            child: DepthScene(
              cfg: cfg,
              depth: cfg.lockDepth,
              middle: clockBehind || deep
                  ? Stack(
                      children: [
                        if (deep) ...cols,
                        if (clockBehind)
                          Positioned(
                            top: clockTop,
                            left: 0,
                            right: 0,
                            child: FadeTransition(
                              opacity: fade,
                              child: RepaintBoundary(
                                child: Shifted(
                                  child: BigClock(style: cfg.lockClockStyle, scale: cfg.clockScale),
                                ),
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
                    if (!deep) ...cols,
                    if (!clockBehind && w.contains('clock'))
                      Positioned(
                        left: 0,
                        right: 0,
                        top: clockTop,
                        child: Shifted(child: item('clock')),
                      ),
                    if (widget.editing && w.contains('clock'))
                      ClockMover(
                        top: clockTop,
                        height: clockH,
                        onDone: (y) => Store.set(cfg.copy(lockClockY: y)),
                        onTap: () => clockSheet(context, lock: true),
                      ),
                    if (widget.editing)
                      Positioned(left: 0, right: 0, bottom: pad.bottom + 10, child: _editBar(cfg, p))
                    else if (w.contains('hint'))
                      Positioned(
                        left: 0,
                        right: 0,
                        bottom: pad.bottom + 22,
                        child: Column(
                          children: [
                            Text('↑', style: R.mono(16, color: p.primary)),
                            const SizedBox(height: 6),
                            Text('SWIPE · 解錠', style: R.eyebrow(p.muted).copyWith(fontFamilyFallback: const ['Jp'])),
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
  }

  // ------------------------------------------------------------ editing

  static const _names = {'seal': 'seal', 'date': 'date', 'battery': 'battery', 'text': 'text', 'hint': 'unlock hint'};

  /// Outlined, tappable widget while editing.
  Widget _editBox(String id, Pal p, Widget child) => GestureDetector(
    behavior: HitTestBehavior.opaque,
    onTap: () => _widgetSheet(id),
    child: DecoratedBox(
      decoration: BoxDecoration(
        border: Border.all(color: p.primary.withValues(alpha: 0.45)),
        borderRadius: BorderRadius.circular(R.radius + 2),
      ),
      child: Padding(padding: const EdgeInsets.all(4), child: child),
    ),
  );

  void _setWidgets(List<String> w) => Store.set(Store.cfg.value.copy(lockWidgets: w));

  Future<void> _widgetSheet(String id) async {
    final c = Store.cfg.value;
    final p = c.pal;
    final w = [...c.lockWidgets];
    final i = w.indexOf(id);
    Widget row(String glyph, String label, VoidCallback on) => InkWell(
      onTap: () {
        Navigator.pop(context);
        on();
      },
      child: Padding(
        padding: const EdgeInsets.symmetric(vertical: 14),
        child: Row(
          children: [
            SizedBox(
              width: 32,
              child: Text(glyph, style: R.jp(16, color: p.primary)),
            ),
            Text(label, style: R.mono(14, color: p.fg)),
          ],
        ),
      ),
    );
    await showModalBottomSheet(
      context: context,
      backgroundColor: Colors.transparent,
      builder: (ctx) => Padding(
        padding: EdgeInsets.fromLTRB(12, 0, 12, MediaQuery.paddingOf(ctx).bottom + 12),
        child: Panel(
          alpha: 0.94,
          padding: const EdgeInsets.fromLTRB(16, 14, 16, 4),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Eyebrow(_names[id] ?? id),
              const SizedBox(height: 4),
              if (id == 'text') row('字', 'edit text', _editText),
              if (i > 0)
                row(
                  '↑',
                  'move up',
                  () => _setWidgets(
                    w
                      ..removeAt(i)
                      ..insert(i - 1, id),
                  ),
                ),
              if (i < w.length - 1)
                row(
                  '↓',
                  'move down',
                  () => _setWidgets(
                    w
                      ..removeAt(i)
                      ..insert(i + 1, id),
                  ),
                ),
              row('外', 'remove', () => _setWidgets(w..remove(id))),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _editText() async {
    final ctl = TextEditingController(text: Store.cfg.value.lockText);
    final p = Store.cfg.value.pal;
    final v = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: p.bg,
        content: TextField(
          controller: ctl,
          autofocus: true,
          style: R.mono(14, color: p.fg).copyWith(fontFamilyFallback: const ['Jp']),
          cursorColor: p.primary,
          onSubmitted: (s) => Navigator.pop(ctx, s),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, ctl.text),
            child: Text('SAVE', style: R.eyebrow(p.primary)),
          ),
        ],
      ),
    );
    ctl.dispose();
    if (v != null) Store.set(Store.cfg.value.copy(lockText: v));
  }

  /// Missing widgets as "+" chips, then wallpaper and done.
  Widget _editBar(Cfg c, Pal p) {
    final missing = lockWidgetIds.where((id) => !c.lockWidgets.contains(id)).toList();
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        if (missing.isNotEmpty)
          Wrap(
            alignment: WrapAlignment.center,
            spacing: 8,
            runSpacing: 8,
            children: [
              for (final id in missing)
                GestureDetector(
                  onTap: () => _setWidgets([...c.lockWidgets, id]),
                  child: Panel(
                    alpha: 0.7,
                    padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                    child: Text('+ ${_names[id] ?? id}', style: R.mono(12, color: p.fg)),
                  ),
                ),
            ],
          ),
        const SizedBox(height: 12),
        Panel(
          alpha: 0.75,
          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.spaceEvenly,
            children: [
              EditTool(
                glyph: '壁',
                label: 'wallpaper',
                onTap: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const WallsPage())),
              ),
              EditTool(glyph: '見', label: 'preview', onTap: Native.previewLock),
              EditTool(glyph: '完', label: 'done', strong: true, onTap: () => Navigator.pop(context)),
            ],
          ),
        ),
      ],
    );
  }
}
