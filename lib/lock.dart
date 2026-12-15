import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'canvas.dart';
import 'edit.dart';
import 'faces.dart';
import 'lock_panel.dart';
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

class _LockScreenState extends State<LockScreen> with TickerProviderStateMixin, WidgetsBindingObserver {
  final cell = ValueNotifier<(List<Sim>, List<String>)>((const [], const []));
  final net = ValueNotifier<(String, int)>(('none', 0));
  bool live = false; // nothing decoded until the lock is actually raised
  late final AnimationController drag = AnimationController(vsync: this, duration: const Duration(milliseconds: 220));
  /// The quick panel pulled down from the top edge (torch, rotate, …).
  late final AnimationController pull = AnimationController(vsync: this, duration: const Duration(milliseconds: 220));
  final _panel = GlobalKey<LockPanelState>();
  bool _awake = true; // screen on, as far as this engine was told
  bool _pulling = false; // this drag started on the top edge
  bool _tip = false; // the editor's how-to line, shown the first few times

  @override
  void initState() {
    super.initState();
    if (widget.editing) {
      live = true;
      _snapshot = Store.cfg.value;
      // how to use the editor: told the first few times, then out of the way
      Store.tip('lockEditor').then((v) {
        if (mounted && v) setState(() => _tip = true);
      });
      Live.refresh();
      return;
    }
    WidgetsBinding.instance.addObserver(this);
    Native.on('shown', _shown);
    Native.on('reset', () {
      springTo(drag, 0);
      pull.value = 0;
    });
    Native.on('wake', () {
      _awake = true;
      pull.value = 0; // belt and braces: never wake to an open panel
      Clock.start();
      Parallax.start();
      _refresh();
    });
    // Screen off with the lock up. The lock is raised at screen off and stays
    // up, never hidden, so its lifecycle never pauses: without this the
    // accelerometer (parallax, ~50 Hz) and the clock ran all night.
    Native.on('sleep', () {
      _awake = false;
      pull.value = 0;
      Clock.stop();
      Parallax.stop();
    });
    // the first raise after a fresh start can beat this engine to its feet,
    // and its "shown" is then lost: ask once
    Native.lockReady().then((up) {
      if (up && !live) _shown();
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    drag.dispose();
    pull.dispose();
    canvas.dispose();
    super.dispose();
  }

  Future<void> _shown() async {
    drag.value = 0;
    pull.value = 0; // never left open for the next person to pick the phone up
    await Store.load();
    if (mounted) setState(() => live = true); // pick up edits made in the home engine
    // raised at screen off ("sleep" lands during the load above): "wake" starts these
    if (!_awake) return;
    Clock.start();
    Parallax.start();
    _refresh();
  }

  List<Notif> notifs = [];

  /// Screen on: what arrived while it was dark.
  Future<void> _refresh() async {
    Live.refresh();
    Native.cell().then((c) => cell.value = c);
    Native.net().then((n) => net.value = n);
    if (!await Native.notifAccess()) return;
    final (l, _, _) = await Native.notifs();
    if (mounted) setState(() => notifs = [for (final n in l) if (!n.silent) n]);
  }

  /// Recent notifications, like any lock screen: tap to unlock and open.
  Widget _shelf(Pal p) {
    // one card per app, newest first, like the stock lock screen
    final groups = <String, List<Notif>>{};
    for (final n in notifs) {
      groups.putIfAbsent(n.pkg, () => []).add(n);
    }
    final all = groups.values.toList();
    final shown = all.take(3).toList();
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 14),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          for (final g in shown)
            for (final n in [g.first])
            GestureDetector(
              onTap: () {
                HapticFeedback.selectionClick();
                springTo(drag, 1);
                Native.unlockOpen(n.key);
              },
              child: Container(
                margin: const EdgeInsets.only(bottom: 6),
                padding: const EdgeInsets.fromLTRB(14, 12, 14, 12),
                decoration: BoxDecoration(
                  color: p.bg.withValues(alpha: 0.62),
                  borderRadius: BorderRadius.circular(20),
                ),
                child: Row(
                  children: [
                    Container(
                      width: 30,
                      height: 30,
                      alignment: Alignment.center,
                      decoration: BoxDecoration(shape: BoxShape.circle, color: p.primary.withValues(alpha: 0.2)),
                      child: n.icon == null
                          ? null
                          : ColorFiltered(
                              colorFilter: ColorFilter.mode(p.primary, BlendMode.srcIn),
                              child: Image.memory(n.icon!, width: 16, height: 16, cacheWidth: 48, gaplessPlayback: true),
                            ),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            Native.showPrivate && n.title.isNotEmpty ? n.title : n.app,
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: R.sans(14, p.fg, w: FontWeight.w600),
                          ),
                          Text(
                            Native.showPrivate
                                ? (n.text ?? n.app)
                                : g.length > 1 ? '${g.length} notifications' : 'Unlock to see',
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: R.sans(13, p.fg.withValues(alpha: 0.75)),
                          ),
                        ],
                      ),
                    ),
                    if (g.length > 1 && Native.showPrivate)
                      Container(
                        margin: const EdgeInsets.only(left: 8),
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                        decoration: BoxDecoration(
                          color: p.fg.withValues(alpha: 0.1),
                          borderRadius: BorderRadius.circular(99),
                        ),
                        child: Text('${g.length}', style: R.sans(12, p.fg, w: FontWeight.w600)),
                      ),
                  ],
                ),
              ),
            ),
          if (all.length > shown.length)
            Text('+${all.length - shown.length} more apps', style: R.sans(12.5, p.muted, w: FontWeight.w600)),
        ],
      ),
    );
  }

  /// What the system status bar shows on any lock screen: carrier, signal, battery.
  Widget _status(Cfg cfg, Pal p) {
    final t = R.sans(12.5, p.fg.withValues(alpha: 0.9), w: FontWeight.w600);
    return SizedBox(
      height: 22,
      child: Row(
        children: [
          ValueListenableBuilder(
            valueListenable: cell,
            builder: (_, c, _) => Text(
              c.$1.isEmpty ? (net.value.$1 == 'none' ? 'No service' : '') : c.$1.map((s) => s.carrier).where((x) => x.isNotEmpty).join(' | '),
              style: t,
            ),
          ),
          const Spacer(),
          if (cfg.barNet)
            ValueListenableBuilder(
              valueListenable: cell,
              builder: (_, c, _) => ValueListenableBuilder(
                valueListenable: net,
                builder: (_, n, _) => CellMeter(sims: c.$1, ims: c.$2, wifi: n.$1 == 'wifi', air: n.$1 == 'air'),
              ),
            ),
          const SizedBox(width: 10),
          ValueListenableBuilder(
            valueListenable: Live.battery,
            builder: (_, b, _) => Text('${b.$2 ? '⚡ ' : ''}${b.$1}%', style: t),
          ),
        ],
      ),
    );
  }

  final _taps = TapCounter();
  final canvas = CanvasCtl();
  Size? _clockBox; // the clock as last drawn; the table below is only a first guess
  Cfg? _snapshot; // the lock as it was when editing began, for Cancel

  /// After this frame, keep the clock's real size; rebuild if it changed.
  void _measureClock() => WidgetsBinding.instance.addPostFrameCallback((_) {
    if (!mounted) return;
    final box = context.findRenderObject() as RenderBox?;
    final r = box == null ? null : canvas.rectOf('clock', box);
    if (r == null) return;
    final b = _clockBox;
    if (b == null || (b.width - r.width).abs() > 1 || (b.height - r.height).abs() > 1) {
      setState(() => _clockBox = r.size);
    }
  });

  /// Free spot (live while dragging), or null when it flows under the clock.
  Offset? _at(Cfg cfg, String id) => canvas.live[id] ?? cfg.placeOf(id);

  /// A widget pinned at its free spot, centred on x, never wider than the screen.
  Widget _free(Size size, Offset at, Widget child) => PlacedAt(at: at, child: child);

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (widget.editing) return;
    // Hidden: stop the tickers but keep the drawn scene and its decoded images,
    // so the next wake shows the lock on the very first frame.
    if (s == AppLifecycleState.paused || s == AppLifecycleState.hidden) {
      pull.value = 0;
      Clock.stop();
      Parallax.stop();
    }
  }

  double get _panelH => 260;

  void _pullBy(double dy) {
    if (pull.value == 0 && dy > 0) {
      HapticFeedback.lightImpact();
      _panel.currentState?.open();
    }
    pull.value = (pull.value + dy / _panelH).clamp(0.0, 1.0);
  }

  void _pullEnd(double v) {
    _pulling = false;
    if (v > 300 || (v >= -300 && pull.value > 0.4)) {
      springTo(pull, 1, velocity: v / _panelH);
    } else {
      springTo(pull, 0, velocity: v / _panelH);
    }
  }

  /// The quick panel over the lock: a dim backdrop that closes it on a tap,
  /// the panel sliding down from the top.
  Widget _withPanel(BuildContext context, Pal p, Widget scene) => Stack(
    children: [
      Positioned.fill(child: scene),
      // a Positioned must sit right in the Stack: the builder goes inside it
      Positioned.fill(
        child: AnimatedBuilder(
          animation: pull,
          builder: (context, child) => pull.value == 0
              ? const SizedBox.shrink()
              : GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () => springTo(pull, 0),
                  onVerticalDragUpdate: (d) => _pullBy(d.delta.dy),
                  onVerticalDragEnd: (d) => _pullEnd(d.primaryVelocity ?? 0),
                  child: ColoredBox(color: Colors.black.withValues(alpha: 0.35 * pull.value)),
                ),
        ),
      ),
      Positioned(
        left: 0,
        right: 0,
        top: 0,
        child: AnimatedBuilder(
          animation: pull,
          // kept built (offstage when shut) so open() always finds its state
          builder: (context, child) => Offstage(
            offstage: pull.value == 0,
            child: FractionalTranslation(translation: Offset(0, pull.value - 1), child: child),
          ),
          child: LockPanel(
            key: _panel,
            onClose: () => springTo(pull, 0),
            onDrag: _pullBy,
            onDragEnd: _pullEnd,
          ),
        ),
      ),
    ],
  );

  void _release(double velocity, double height) {
    final v = -velocity / (height * 0.5);
    if (drag.value > 0.35 || velocity < -600) {
      HapticFeedback.lightImpact();
      springTo(drag, 1, velocity: v);
      Native.unlock();
    } else {
      springTo(drag, 0, velocity: v);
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
          builder: (context, cfg, _) => ListenableBuilder(
            listenable: canvas,
            builder: (context, _) {
              final p = cfg.pal;
              if (!live) return ColoredBox(color: p.bg);
              final w = cfg.lockWidgets;
              final clockAt = _at(cfg, 'clock')!;
              final clockScale = cfg.clockScale * (canvas.liveScale['clock'] ?? cfg.wScale('clock'));
              final clockH = !w.contains('clock')
                  ? 0.0
                  : _clockBox?.height ?? clockHeight(cfg.lockClockStyle, clockScale, date: cfg.dateFmt);
              _measureClock();
              // editing draws everything in front, where it can be touched
              final clockBehind =
                  !widget.editing &&
                  cfg.lockDepth &&
                  w.contains('clock') &&
                  (cfg.clockAlwaysBehind() || !cfg.clockBuried(
                    clockAt.dy,
                    clockH / size.height,
                    x: clockAt.dx,
                    w: _clockBox == null ? (0.75 * clockScale).clamp(0.3, 0.95) : _clockBox!.width / size.width,
                    screen: size,
                    dateBelow: cfg.dateUnder(cfg.lockClockStyle),
                  ));
              final fade = ReverseAnimation(drag);
              final clockTop = size.height * clockAt.dy;
              final ci = w.indexOf('clock');
              final body = w.where((id) => id != 'hint' && id != 'clock' && _at(cfg, id) == null).toList();
              final before = ci < 0 ? <String>[] : w.take(ci).where(body.contains).toList();
              final after = body.where((id) => !before.contains(id)).toList();

              // how bright the wall is behind each one, so bare text can turn dark
              final clockW = _clockBox == null ? 0.7 : _clockBox!.width / size.width;
              final clockLum = cfg.clockLum(cfg.lockClockStyle, clockAt.dy, clockH / size.height, x: clockAt.dx, w: clockW, screen: size);
              double? lumOf(String id) {
                if (id == 'clock') return clockLum.face;
                final at = _at(cfg, id);
                if (at != null) return cfg.wallLumAt(at.dy, 0.06, x: at.dx, w: 0.45, screen: size);
                // flowing above or below the clock
                final y = before.contains(id) ? clockAt.dy - 0.1 : clockAt.dy + clockH / size.height;
                return cfg.wallLumAt(y.clamp(0, 0.9), 0.1, screen: size);
              }

              Widget item(String id) => EditFrame(
                ctl: canvas,
                id: id,
                editing: widget.editing,
                child: WidgetFace(
                  id: id,
                  cfg: cfg,
                  home: false,
                  scale: canvas.liveScale[id],
                  stretch: canvas.liveStretch[id],
                  lum: lumOf(id),
                  dateLum: id == 'clock' ? clockLum.date : null,
                ),
              );
              final scene = _scene(context, cfg, p, size, pad, w, clockBehind, fade, clockTop, clockH, before, after, item);
              return widget.editing ? scene : _withPanel(context, p, scene);
            },
          ),
        ),
      ),
    );
  }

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
    // widgets without a spot of their own flow in line: those ordered before
    // the clock stack upward from its top edge, the rest down from its bottom
    final cols = <Widget>[
      Positioned(
        left: 20,
        right: 20,
        top: safeTop(context) + 4,
        height: (clockTop - safeTop(context) - 12).clamp(0, size.height),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.end,
          children: [for (final id in before) Padding(padding: const EdgeInsets.only(bottom: 14), child: item(id))],
        ),
      ),
      Positioned(
        left: 20,
        right: 20,
        top: clockTop + clockH + 4,
        child: Column(
          children: [for (final id in after) Padding(padding: const EdgeInsets.only(top: 14), child: item(id))],
        ),
      ),
    ];
    // "widgets deep" (never while editing): each free widget goes behind the
    // subject only where the subject leaves it readable, like the clock;
    // one it would bury stays in front instead of vanishing
    final deep = cfg.widgetDepth && cfg.lockDepth && !widget.editing;
    bool buried(String id, Offset at) => cfg.clockBuried(at.dy, 0.06, x: at.dx, w: 0.3, screen: size);
    final freeIds = [for (final id in w) if (id != 'clock' && id != 'hint' && _at(cfg, id) != null) id];
    final freeBack = [for (final id in freeIds) if (deep && !buried(id, _at(cfg, id)!)) _free(size, _at(cfg, id)!, item(id))];
    final freeFront = [for (final id in freeIds) if (!deep || buried(id, _at(cfg, id)!)) _free(size, _at(cfg, id)!, item(id))];
    // the columns under and over the clock, as one
    final colsBuried = deep && cfg.clockBuried(clockTop / size.height + clockH / size.height, 0.12, screen: size);
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      // same setting as home: double tap puts the screen back to sleep
      onTapUp: (d) {
        if (widget.editing) {
          canvas.sel = null;
          return;
        }
        if (cfg.tapLock && _taps.tap(d.globalPosition)) Native.sys('lock');
      },
      onVerticalDragStart: widget.editing
          ? null
          // from the top edge: the quick panel, not the unlock
          : (d) => _pulling = d.globalPosition.dy < safeTop(context) + 48,
      onVerticalDragUpdate: widget.editing
          ? null
          : (d) => _pulling
              ? _pullBy(d.delta.dy)
              : drag.value = (drag.value - d.delta.dy / (size.height * 0.5)).clamp(0, 1),
      onVerticalDragEnd: widget.editing
          ? null
          : (d) => _pulling ? _pullEnd(d.primaryVelocity ?? 0) : _release(d.primaryVelocity ?? 0, size.height),
      child: Stack(
        children: [
          Positioned.fill(
            child: DepthScene(
              cfg: cfg,
              depth: cfg.lockDepth,
              middle: clockBehind || deep
                  ? Stack(
                      children: [
                        if (deep && !colsBuried) ...cols,
                        ...freeBack,
                        if (clockBehind)
                          _free(
                            size,
                            _at(cfg, 'clock')!,
                            FadeTransition(
                              opacity: fade,
                              child: RepaintBoundary(child: item('clock')),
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
                    if (!widget.editing)
                      Positioned(
                        left: 22,
                        right: 18,
                        top: 0,
                        height: safeTop(context).clamp(30, 60).toDouble(),
                        child: Center(child: _status(cfg, p.inkFor(cfg.wallLumAt(0, 0.035, w: 1, screen: size)))),
                      ),
                    if (!deep || colsBuried) ...cols,
                    ...freeFront,
                    if (!clockBehind && w.contains('clock')) _free(size, _at(cfg, 'clock')!, item('clock')),
                    if (!widget.editing && notifs.isNotEmpty)
                      Positioned(
                        left: 0,
                        right: 0,
                        bottom: pad.bottom + (w.contains('hint') ? 86 : 22),
                        child: _shelf(p),
                      ),
                    if (!widget.editing && w.contains('hint'))
                      Positioned(
                        left: 0,
                        right: 0,
                        bottom: pad.bottom + 22,
                        // over a bright floor (fire, sand, snow) the hint turns dark
                        child: Builder(
                          builder: (context) {
                            final q = p.inkFor(cfg.wallLumAt(1 - (pad.bottom + 70) / size.height, 0.04, w: 0.4, screen: size));
                            final glow = [Shadow(color: q.bg.withValues(alpha: 0.6), blurRadius: 10)];
                            return Column(
                              children: [
                                Text('↑', style: R.mono(16, color: q.primary).copyWith(shadows: glow)),
                                const SizedBox(height: 6),
                                Text(
                                  R.k('SWIPE · 解錠', 'SWIPE UP'),
                                  style: R.eyebrow(q.fg.withValues(alpha: 0.85))
                                      .copyWith(fontFamilyFallback: const ['Jp'], shadows: glow),
                                ),
                              ],
                            );
                          },
                        ),
                      ),
                  ],
                ),
              ),
            ),
          ),
          if (widget.editing) ...[
            Positioned.fill(
              child: EditLayer(
                ctl: canvas,
                ids: [for (final id in w) if (id != 'hint') id],
                scaleOf: (id) => cfg.wScale(id),
                stretchOf: (id) => cfg.wStretch(id),
                onStretch: (id, st) => Store.set(Store.cfg.value.withStretch(id, st)),
                top: (safeTop(context) + 4) / size.height,
                bottom: 1 - (pad.bottom + 190) / size.height,
                onPlace: (id, at) => Store.set(Store.cfg.value.withPlace(id, at)),
                onScale: (id, s) => Store.set(Store.cfg.value.withStyle(id, 's', s)),
                onTap: _open,
                onRemove: _remove,
              ),
            ),
            Positioned(left: 0, right: 0, bottom: pad.bottom + 10, child: _bottomBar(cfg, p)),
          ],
        ],
      ),
    );
  }

  // ------------------------------------------------------------ editing

  void _setWidgets(List<String> w) => Store.set(Store.cfg.value.copy(lockWidgets: w));

  void _remove(String id) {
    HapticFeedback.lightImpact();
    final c = Store.cfg.value;
    Store.set(c.copy(lockWidgets: [...c.lockWidgets]..remove(id)).unplaced(id));
  }

  /// Tapping something opens its options, iOS-style; the screen stays visible above.
  void _open(String id) {
    if (id == 'clock') {
      clockSheet(context, lock: true);
      return;
    }
    final c = Store.cfg.value;
    widgetSheet(
      context,
      id,
      home: false,
      onRemove: () => _remove(id),
      onUnplace: c.placeOf(id) == null ? null : () => Store.set(Store.cfg.value.unplaced(id)),
    );
  }

  Future<void> _add() async {
    final id = await widgetGallery(context, home: false, footer: _hintSwitch());
    if (id == null || !mounted) return;
    // drop it just under the lowest thing on screen, centred
    final box = context.findRenderObject() as RenderBox?;
    final h = MediaQuery.sizeOf(context).height;
    var y = 0.3;
    final c = Store.cfg.value;
    if (box != null) {
      for (final o in c.lockWidgets) {
        final r = canvas.rectOf(o, box);
        if (r != null && r.bottom / h + 0.025 > y) y = r.bottom / h + 0.025;
      }
    }
    if (y > 0.62) y = 0.42;
    HapticFeedback.selectionClick();
    await Store.set(c.copy(lockWidgets: [...c.lockWidgets, id]).withPlace(id, Offset(0.5, y)));
    canvas.sel = id;
  }

  Widget _hintSwitch() => ValueListenableBuilder(
    valueListenable: Store.cfg,
    builder: (context, c, _) {
      final on = c.lockWidgets.contains('hint');
      return Padding(
        padding: const EdgeInsets.only(top: 12),
        child: Row(
          children: [
            Expanded(child: Text('"Swipe up" hint at the bottom', style: R.sans(14, c.pal.fg))),
            Switch(
              value: on,
              activeThumbColor: c.pal.bg,
              activeTrackColor: c.pal.primary,
              onChanged: (v) => _setWidgets(v ? [...c.lockWidgets, 'hint'] : ([...c.lockWidgets]..remove('hint'))),
            ),
          ],
        ),
      );
    },
  );

  Widget _pill(Pal p, String label, VoidCallback onTap, {bool strong = false}) => GestureDetector(
    onTap: () {
      HapticFeedback.selectionClick();
      onTap();
    },
    child: Container(
      alignment: Alignment.center,
      padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 11),
      decoration: BoxDecoration(
        color: strong ? p.primary : p.bg.withValues(alpha: 0.72),
        borderRadius: BorderRadius.circular(99),
      ),
      child: Text(label, style: R.sans(15, strong ? p.bg : p.fg, w: FontWeight.w600)),
    ),
  );

  Widget _round(Pal p, IconData icon, String label, VoidCallback onTap, {bool strong = false}) => GestureDetector(
    behavior: HitTestBehavior.opaque,
    onTap: () {
      HapticFeedback.selectionClick();
      onTap();
    },
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Container(
          width: strong ? 60 : 50,
          height: strong ? 60 : 50,
          decoration: BoxDecoration(
            color: strong ? p.primary : p.bg.withValues(alpha: 0.72),
            shape: BoxShape.circle,
          ),
          child: Icon(icon, color: strong ? p.bg : p.fg, size: strong ? 30 : 22),
        ),
        const SizedBox(height: 6),
        Text(label, style: R.sans(12, p.fg, w: FontWeight.w600).copyWith(
          shadows: [Shadow(color: p.bg.withValues(alpha: 0.8), blurRadius: 8)],
        )),
      ],
    ),
  );

  /// Everything the editor adds sits low, clear of the clock and the widgets:
  /// a hint, the three tools, then Cancel and Done.
  Widget _bottomBar(Cfg c, Pal p) => Column(
    mainAxisSize: MainAxisSize.min,
    children: [
      if (_tip) ...[
        IgnorePointer(
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
            decoration: BoxDecoration(color: p.bg.withValues(alpha: 0.55), borderRadius: BorderRadius.circular(99)),
            child: Text('Tap to style · drag to move · pinch to resize', style: R.sans(12, p.fg.withValues(alpha: 0.85))),
          ),
        ),
        const SizedBox(height: 14),
      ],
      Row(
        mainAxisAlignment: MainAxisAlignment.spaceEvenly,
        crossAxisAlignment: CrossAxisAlignment.end,
        children: [
          _round(p, Icons.wallpaper_outlined, 'Wallpaper', () {
            Navigator.of(context).push(MaterialPageRoute(builder: (_) => const WallsPage()));
          }),
          _round(p, Icons.add, 'Add widget', _add, strong: true),
          _round(p, Icons.visibility_outlined, 'Preview', Native.previewLock),
        ],
      ),
      const SizedBox(height: 14),
      Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16),
        child: Row(
          children: [
            Expanded(
              child: _pill(p, 'Cancel', () {
                if (_snapshot != null) Store.set(_snapshot!);
                Navigator.pop(context);
              }),
            ),
            const SizedBox(width: 12),
            Expanded(child: _pill(p, 'Done', () => Navigator.pop(context), strong: true)),
          ],
        ),
      ),
    ],
  );
}
