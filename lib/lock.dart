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
  final cell = ValueNotifier<(List<Sim>, List<String>)>((const [], const []));
  final net = ValueNotifier<(String, int)>(('none', 0));
  bool live = false; // nothing decoded until the lock is actually raised
  late final AnimationController drag = AnimationController(vsync: this, duration: const Duration(milliseconds: 220));

  @override
  void initState() {
    super.initState();
    if (widget.editing) {
      live = true;
      Native.battery().then((b) => battery.value = b);
      _loadAlarm();
      return;
    }
    WidgetsBinding.instance.addObserver(this);
    Native.on('shown', _shown);
    Native.on('reset', () => springTo(drag, 0));
    Native.on('wake', _refresh);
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
    _loadAlarm();
    _refresh();
  }

  List<Notif> notifs = [];

  /// Screen on: what arrived while it was dark.
  Future<void> _refresh() async {
    battery.value = await Native.battery();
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
                builder: (_, n, _) => CellMeter(sims: c.$1, ims: c.$2, wifi: n.$1 == 'wifi'),
              ),
            ),
          const SizedBox(width: 10),
          ValueListenableBuilder(
            valueListenable: battery,
            builder: (_, b, _) => Text('${b.$2 ? '⚡ ' : ''}${b.$1}%', style: t),
          ),
        ],
      ),
    );
  }

  final _taps = TapCounter();
  int? alarm; // next alarm, epoch ms
  final Map<String, double> _pinch = {}; // live size while pinching
  final Map<String, Offset> _drag = {}; // live position while dragging
  double _s0 = 1;
  String? sel; // widget the pinch applies to (editing)

  /// Free position: centre x and top y as screen fractions. Null = flows
  /// above/below the clock as before. The clock always has one.
  Offset? _at(Cfg cfg, String id) {
    final live = _drag[id];
    if (live != null) return live;
    final m = cfg.lockStyle[id] as Map?;
    if (id == 'clock') return Offset((m?['x'] as num?)?.toDouble() ?? 0.5, cfg.lockClockY);
    final x = (m?['x'] as num?)?.toDouble(), y = (m?['y'] as num?)?.toDouble();
    return x == null || y == null ? null : Offset(x, y);
  }

  /// A widget pinned at its free position, centred on x, never wider than the screen.
  Widget _free(Size size, Offset at, Widget child) => Positioned(
    left: at.dx * size.width,
    top: at.dy * size.height,
    child: FractionalTranslation(
      translation: const Offset(-0.5, 0),
      child: ConstrainedBox(constraints: BoxConstraints(maxWidth: size.width - 24), child: child),
    ),
  );

  double _sizeOf(Cfg cfg, String id) => _pinch[id] ?? cfg.wScale(id);

  void _startGesture(String id) {
    setState(() => sel = id);
    _s0 = _sizeOf(Store.cfg.value, id);
  }

  /// One finger moves the widget, two resize it.
  void _gesture(String id, ScaleUpdateDetails d, Size size) {
    final c = Store.cfg.value;
    if (d.pointerCount >= 2) {
      setState(() => _pinch[id] = (_s0 * d.scale).clamp(0.5, 2.5));
      return;
    }
    final at = _at(c, id) ?? Offset(0.5, (d.focalPoint.dy / size.height) - 0.03);
    setState(
      () => _drag[id] = Offset(
        (at.dx + d.focalPointDelta.dx / size.width).clamp(0.08, 0.92),
        (at.dy + d.focalPointDelta.dy / size.height).clamp(0.02, 0.94),
      ),
    );
  }

  void _endGesture(String id) {
    var c = Store.cfg.value;
    final s = _pinch.remove(id), at = _drag.remove(id);
    if (s != null) c = c.withStyle(id, 's', s);
    if (at != null) {
      c = c.withStyle(id, 'x', at.dx);
      c = id == 'clock' ? c.copy(lockClockY: at.dy) : c.withStyle(id, 'y', at.dy);
    }
    Store.set(c);
  }

  Future<void> _loadAlarm() async {
    final a = await Native.nextAlarm();
    if (mounted) setState(() => alarm = a);
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (widget.editing) return;
    // Hidden: stop the tickers but keep the drawn scene and its decoded images,
    // so the next wake shows the lock on the very first frame.
    if (s == AppLifecycleState.paused || s == AppLifecycleState.hidden) {
      Clock.stop();
      Parallax.stop();
    }
  }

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
          builder: (context, cfg, _) {
            final p = cfg.pal;
            if (!live) return ColoredBox(color: p.bg);
            final w = cfg.lockWidgets;
            final clockBehind =
                cfg.lockDepth &&
                w.contains('clock') &&
                !cfg.clockBuried(
                  cfg.lockClockY,
                  clockHeight(cfg.lockClockStyle, cfg.clockScale, date: cfg.dateFmt) / size.height,
                  x: _at(cfg, 'clock')!.dx,
                  w: (0.75 * cfg.wScale('clock')).clamp(0.3, 0.95),
                  screen: size,
                );
            final fade = ReverseAnimation(drag);
            final clockTop = size.height * cfg.lockClockY;
            final clockH = w.contains('clock')
                ? clockHeight(cfg.lockClockStyle, cfg.clockScale, date: cfg.dateFmt)
                : 0.0;
            final ci = w.indexOf('clock');
            final body = w.where((id) => id != 'hint' && id != 'clock' && _at(cfg, id) == null).toList();
            final before = ci < 0 ? <String>[] : w.take(ci).where(body.contains).toList();
            final after = body.where((id) => !before.contains(id)).toList();

            Widget item(String id) =>
                widget.editing ? _editBox(id, p, _item(id, cfg, p)) : _item(id, cfg, p);
            return _scene(context, cfg, p, size, pad, w, clockBehind, fade, clockTop, clockH, before, after, item);
          },
        ),
      ),
    );
  }

  /// A lock widget with its own look: size, card or bare, colour.
  Widget _item(String id, Cfg cfg, Pal p) {
    if (id == 'clock') return BigClock(style: cfg.lockClockStyle, scale: cfg.clockScale * _sizeOf(cfg, 'clock'));
    if (id == 'seal') {
      return Padding(
        padding: const EdgeInsets.only(bottom: 10),
        child: Scaled(
          scale: _sizeOf(cfg, id),
          child: Seal(size: 34, color: _tint(cfg, id, p).primary),
        ),
      );
    }
    final tp = _tint(cfg, id, p);
    final body = _content(id, cfg, tp);
    if (body == null) return const SizedBox.shrink();
    final pad = EdgeInsets.symmetric(horizontal: 12, vertical: id == 'calendar' ? 10 : 8);
    return Padding(
      padding: const EdgeInsets.only(top: 14),
      child: Scaled(
        scale: _sizeOf(cfg, id),
        child: PalScope(
          pal: tp,
          child: cfg.wCard(id) ? Panel(alpha: 0.45, padding: pad, child: body) : Padding(padding: pad, child: body),
        ),
      ),
    );
  }

  /// Palette for one widget: its tint replaces fg (and primary for "accent").
  Pal _tint(Cfg cfg, String id, Pal p) => switch (cfg.wTint(id)) {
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

  Widget? _content(String id, Cfg cfg, Pal p) => switch (id) {
    'date' => ValueListenableBuilder(valueListenable: Clock.now, builder: (_, n, _) => Eyebrow(dateLine(n), s: 1.2)),
    'battery' => ValueListenableBuilder(
      valueListenable: battery,
      builder: (_, b, _) => BatteryMeter(level: b.$1, charging: b.$2),
    ),
    'text' => Text(
      cfg.lockText,
      textAlign: TextAlign.center,
      style: R.mono(13, color: p.fg).copyWith(fontFamilyFallback: const ['Jp', 'sans-serif']),
    ),
    'alarm' => Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Text('󰀠', style: R.mono(14, color: p.primary)),
        const SizedBox(width: 8),
        Text(_alarmText(cfg), style: R.mono(13, color: p.fg)),
      ],
    ),
    'calendar' => ValueListenableBuilder(
      valueListenable: Clock.now,
      builder: (_, n, _) => MonthGrid(now: n),
    ),
    'progress' => ValueListenableBuilder(
      valueListenable: Clock.now,
      builder: (_, n, _) => DayProgress(now: n),
    ),
    _ => null,
  };

  String _alarmText(Cfg cfg) {
    if (alarm == null) return 'no alarm';
    final t = DateTime.fromMillisecondsSinceEpoch(alarm!);
    final h = cfg.hour24 ? t.hour : (t.hour % 12 == 0 ? 12 : t.hour % 12);
    final hm =
        '${h.toString().padLeft(2, '0')}:${t.minute.toString().padLeft(2, '0')}${cfg.hour24 ? '' : (t.hour < 12 ? ' am' : ' pm')}';
    return '${weekdayEn[t.weekday - 1].toLowerCase()} $hm';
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
      for (final id in w)
        if (id != 'clock' && id != 'hint' && _at(cfg, id) != null) _free(size, _at(cfg, id)!, item(id)),
    ];
    // "widgets deep": they sit behind the subject too (not while editing: taps must reach them)
    final deep = cfg.widgetDepth && cfg.lockDepth && !widget.editing;
    return GestureDetector(
      behavior: HitTestBehavior.opaque,
      onScaleStart: widget.editing && sel != null ? (_) => _startGesture(sel!) : null,
      onScaleUpdate: widget.editing && sel != null
          ? (d) {
              if (d.pointerCount >= 2) _gesture(sel!, d, size);
            }
          : null,
      onScaleEnd: widget.editing && sel != null ? (_) => _endGesture(sel!) : null,
      // same setting as home: double tap puts the screen back to sleep
      onTapUp: (d) {
        if (widget.editing) return setState(() => sel = null);
        if (cfg.tapLock && _taps.tap(d.globalPosition)) Native.sys('lock');
      },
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
                          _free(
                            size,
                            _at(cfg, 'clock')!,
                            FadeTransition(
                              opacity: fade,
                              child: RepaintBoundary(child: _item('clock', cfg, p)),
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
                      Positioned(left: 22, right: 18, top: 0, height: safeTop(context).clamp(30, 60).toDouble(), child: Center(child: _status(cfg, p))),
                    if (!deep) ...cols,
                    if ((!clockBehind || widget.editing) && w.contains('clock'))
                      _free(size, _at(cfg, 'clock')!, item('clock')),
                    if (!widget.editing && notifs.isNotEmpty)
                      Positioned(
                        left: 0,
                        right: 0,
                        bottom: pad.bottom + (w.contains('hint') ? 86 : 22),
                        child: _shelf(p),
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

  static const _names = {
    'seal': 'seal',
    'date': 'date',
    'battery': 'battery',
    'text': 'text',
    'alarm': 'next alarm',
    'calendar': 'calendar',
    'progress': 'day & year',
    'hint': 'unlock hint',
  };

  /// Look of one widget, changed live while the sheet stays open:
  /// card or bare, colour, size (pinch does the same on the widget itself).
  Widget _styleRow(String id, Pal p) => StatefulBuilder(
    builder: (context, set) {
      final c = Store.cfg.value;
      void put(String k, Object v) {
        Store.set(Store.cfg.value.withStyle(id, k, v));
        set(() {});
      }

      Widget chip(String label, bool on, VoidCallback tap) => GestureDetector(
        onTap: tap,
        child: Container(
          margin: const EdgeInsets.only(right: 6, bottom: 6),
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
          decoration: BoxDecoration(
            color: on ? p.primary : p.bg.withValues(alpha: 0.4),
            border: Border.all(color: on ? p.primary : p.muted.withValues(alpha: 0.4)),
            borderRadius: BorderRadius.circular(R.radius),
          ),
          child: Text(label, style: R.mono(11.5, color: on ? p.bg : p.fg)),
        ),
      );
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const SizedBox(height: 8),
          Wrap(
            children: [
              if (id != 'seal') ...[
                chip('card', c.wCard(id), () => put('card', true)),
                chip('bare', !c.wCard(id), () => put('card', false)),
              ],
              for (final t in ['auto', 'accent', 'light', 'gold']) chip(t, c.wTint(id) == t, () => put('tint', t)),
            ],
          ),
          Row(
            children: [
              Text('SIZE', style: R.eyebrow(p.muted, 0.8)),
              Expanded(
                child: Slider(
                  value: c.wScale(id).clamp(0.6, 2.2),
                  min: 0.6,
                  max: 2.2,
                  activeColor: p.primary,
                  onChanged: (v) => put('s', v),
                ),
              ),
            ],
          ),
        ],
      );
    },
  );

  /// Outlined, tappable widget while editing.
  /// Editing frame: tap selects (tap again for options), drag moves, pinch
  /// resizes; the pinch also works anywhere on screen for the selected one.
  Widget _editBox(String id, Pal p, Widget child) => LayoutBuilder(
    builder: (context, _) {
      final size = MediaQuery.sizeOf(context);
      final on = sel == id;
      return GestureDetector(
        behavior: HitTestBehavior.opaque,
        onTap: () {
          if (!on) return setState(() => sel = id);
          id == 'clock' ? clockSheet(context, lock: true) : _widgetSheet(id);
        },
        onScaleStart: (_) => _startGesture(id),
        onScaleUpdate: (d) => _gesture(id, d, size),
        onScaleEnd: (_) => _endGesture(id),
        child: DecoratedBox(
          decoration: BoxDecoration(
            border: Border.all(color: p.primary.withValues(alpha: on ? 0.95 : 0.4), width: on ? 1.6 : 1),
            borderRadius: BorderRadius.circular(R.radius + 2),
          ),
          child: Padding(padding: const EdgeInsets.all(4), child: child),
        ),
      );
    },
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
              _styleRow(id, p),
              if (_at(c, id) != null)
                row('戻', 'back in line', () {
                  final m = {...?(c.lockStyle[id] as Map?)?.cast<String, dynamic>()}
                    ..remove('x')
                    ..remove('y');
                  Store.set(Store.cfg.value.copy(lockStyle: {...Store.cfg.value.lockStyle, id: m}));
                }),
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
