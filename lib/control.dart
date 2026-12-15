import 'settings.dart';
import 'dart:async';

import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'notifs.dart';
import 'theme.dart';
import 'widgets.dart';

/// 制御 — the ryoku control center. Pulled down from the top of home.
/// Only listens to notification changes while it is open.
class ControlCenter extends StatefulWidget {
  const ControlCenter({super.key, required this.onDrag, required this.onDragEnd, required this.onClose});
  final void Function(double dy) onDrag;
  final void Function(double velocity) onDragEnd;
  final VoidCallback onClose;

  @override
  State<ControlCenter> createState() => ControlCenterState();
}

class ControlCenterState extends State<ControlCenter> {
  bool access = true;
  List<Notif> notifs = [];
  Media? media;
  bool dnd = false;
  double bright = 0.5;
  bool canBright = false;
  bool autoBright = false;
  Timer? _debounce;
  Map<String, bool> states = const {};
  (List<Sim>, List<String>) cell = (const [], const []);

  /// Called by home when the panel starts opening.
  Future<void> open() async {
    editTiles = false;
    _resetGesture();
    Native.on('cc', _changed);
    // all at once: the panel is already moving under the finger
    final r = await Future.wait([Store.ccTiles(), Native.notifAccess(), Native.brightness(), Native.states(), Native.cell()]);
    order = r[0] as List<String>?;
    access = r[1] as bool;
    final b = r[2] as ({double v, bool can, bool auto});
    bright = b.v;
    canBright = b.can;
    autoBright = b.auto;
    states = r[3] as Map<String, bool>;
    cell = r[4] as (List<Sim>, List<String>);
    if (mounted) setState(() {});
    if (access) Native.ccWatch(true);
    await _load();
  }

  /// Called by home when the panel is fully closed: stop listening, drop art.
  void close() {
    _resetGesture();
    Native.ccWatch(false);
    _debounce?.cancel();
    if (mounted && (notifs.isNotEmpty || media != null)) {
      setState(() {
        notifs = [];
        media = null;
      });
    }
  }

  void _changed() {
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 150), _load);
  }

  Future<void> _load() async {
    if (!access) {
      if (mounted) setState(() {});
      return;
    }
    final (l, m, d) = await Native.notifs();
    if (!mounted) return;
    setState(() {
      notifs = l;
      media = m;
      dnd = d;
    });
  }

  @override
  void dispose() {
    _debounce?.cancel();
    super.dispose();
  }

  // ------------------------------------------------- swipe up anywhere

  // An upward swipe from anywhere on the panel takes the panel with it, like a
  // sheet. A list that can still scroll takes the swipe first; once it is at
  // its end the same swipe carries on as the panel's. Sideways gestures
  // (brightness, swiping a notification away) and tile editing are left alone.
  int? _ptr;
  Offset _p0 = Offset.zero;
  bool _follow = false; // the panel moves with the finger
  bool _listMoving = false; // a list is scrolling this gesture
  VelocityTracker? _vt;

  /// The panel can be taken down natively mid-gesture (an app opening, the
  /// screen going off): that finger's up never arrives, and a stale pointer
  /// would make the panel deaf to every swipe after it.
  void _resetGesture() {
    _ptr = null;
    _follow = _listMoving = false;
  }

  void _down(PointerDownEvent e) {
    if (_ptr != null) return; // second finger: ignore
    _ptr = e.pointer;
    _p0 = e.position;
    _follow = _listMoving = false;
    _vt = VelocityTracker.withKind(e.kind)..addPosition(e.timeStamp, e.position);
  }

  void _move(PointerMoveEvent e) {
    if (e.pointer != _ptr) return;
    _vt?.addPosition(e.timeStamp, e.position);
    if (_follow) {
      widget.onDrag(e.delta.dy);
      return;
    }
    if (_listMoving || editTiles) return;
    final d = e.position - _p0;
    // upward, mostly vertical, past the touch slop: the panel's from here on
    if (d.dy < -kTouchSlop && d.dy.abs() > d.dx.abs() * 1.5) _follow = true;
  }

  void _up(PointerEvent e) {
    if (e.pointer != _ptr) return;
    _ptr = null;
    if (_follow) {
      _follow = false;
      widget.onDragEnd(e is PointerUpEvent ? (_vt?.getVelocity().pixelsPerSecond.dy ?? 0) : 0);
    }
  }

  bool _scroll(ScrollNotification n) {
    if (n.metrics.axis != Axis.vertical || _ptr == null) return false;
    // the list really moved under the finger: it owns this swipe
    if (n is ScrollUpdateNotification && n.dragDetails != null && (n.scrollDelta ?? 0) != 0) {
      _follow = false;
      _listMoving = true;
    }
    // pushed past its end: hand the swipe on to the panel
    if (n is OverscrollNotification && n.dragDetails != null && n.overscroll > 0 && !editTiles) {
      _listMoving = false;
      if (!_follow) {
        _follow = true;
        widget.onDrag(-n.overscroll);
      }
    }
    return false;
  }

  @override
  Widget build(BuildContext context) {
    return Listener(
      onPointerDown: _down,
      onPointerMove: _move,
      onPointerUp: _up,
      onPointerCancel: _up,
      child: NotificationListener<ScrollNotification>(onNotification: _scroll, child: _panel(context)),
    );
  }

  Widget _panel(BuildContext context) {
    final p = Pal.of(context);
    final pad = MediaQuery.paddingOf(context);

    return Padding(
      padding: EdgeInsets.fromLTRB(12, safeTop(context) + 4, 12, pad.bottom + 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // header: time + date (swiping up anywhere closes the panel)
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            child: Padding(
              padding: const EdgeInsets.fromLTRB(4, 4, 4, 12),
              child: ValueListenableBuilder(
                valueListenable: Clock.now,
                builder: (_, n, _) => Row(
                  crossAxisAlignment: CrossAxisAlignment.end,
                  children: [
                    Text(
                      hhmm(n),
                      style: R.mono(40, color: p.fg, w: FontWeight.w700, track: -1).copyWith(height: 1),
                    ),
                    const SizedBox(width: 12),
                    Padding(padding: const EdgeInsets.only(bottom: 6), child: Eyebrow(dateLine(n))),
                    const Spacer(),
                    Padding(
                      padding: const EdgeInsets.only(bottom: 4),
                      child: R.look.kanji ? Text('制御', style: R.jp(18, color: p.primary)) : const SizedBox.shrink(),
                    ),
                  ],
                ),
              ),
            ),
          ),
          _toggles(p),
          const SizedBox(height: 10),
          _brightness(p),
          if (media != null) ...[const SizedBox(height: 10), _media(p, media!)],
          const SizedBox(height: 10),
          Expanded(child: _notifications(p)),
          // pull-up handle
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTap: widget.onClose,
            child: Padding(
              padding: const EdgeInsets.only(top: 12, bottom: 4),
              child: Center(child: Container(width: 44, height: 3, color: p.muted.withValues(alpha: 0.6))),
            ),
          ),
        ],
      ),
    );
  }

  // ------------------------------------------------------------ toggles

  /// Saved tile order; tiles left out are hidden. Null = every tile, default order.
  List<String>? order;
  bool editTiles = false;

  List<String> shown(Map<String, Widget> all) => order == null
      ? all.keys.toList()
      : [
          for (final k in order!)
            if (all.containsKey(k)) k,
        ];

  void _saveOrder(List<String> v) {
    setState(() => order = v);
    Store.setCcTiles(v);
  }

  /// Long-press a tile to get here: drag to reorder, tap − to hide, tap + to add back.
  Widget _tileEditor(Pal p, Map<String, Widget> all) {
    final on = shown(all);
    final off = [
      for (final k in all.keys)
        if (!on.contains(k)) k,
    ];
    return LayoutBuilder(
      builder: (context, box) {
        final w = (box.maxWidth - 1) / 4;
        Widget cell(String k, Widget badge, VoidCallback tap) => SizedBox(
          width: w,
          child: Stack(
            children: [
              IgnorePointer(child: all[k]!),
              Positioned(
                right: 4,
                top: 0,
                child: GestureDetector(onTap: tap, child: badge),
              ),
            ],
          ),
        );
        Widget badge(String g, Color c) => Container(
          width: 20,
          height: 20,
          alignment: Alignment.center,
          decoration: BoxDecoration(color: c, shape: BoxShape.circle),
          child: Text(
            g,
            style: R.mono(13, color: p.bg, w: FontWeight.w700),
          ),
        );
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Wrap(
              runSpacing: 6,
              children: [
                for (final k in on)
                  DragTarget<String>(
                    onWillAcceptWithDetails: (d) => d.data != k,
                    onAcceptWithDetails: (d) {
                      final v = [...on]..remove(d.data);
                      v.insert(v.indexOf(k), d.data);
                      _saveOrder(v);
                    },
                    builder: (_, cand, _) => Opacity(
                      opacity: cand.isEmpty ? 1 : 0.5,
                      child: LongPressDraggable<String>(
                        data: k,
                        delay: const Duration(milliseconds: 120),
                        feedback: Material(
                          type: MaterialType.transparency,
                          child: SizedBox(width: w, child: all[k]!),
                        ),
                        childWhenDragging: Opacity(
                          opacity: 0.25,
                          child: SizedBox(width: w, child: all[k]!),
                        ),
                        child: cell(k, badge('−', p.urgent), () => _saveOrder([...on]..remove(k))),
                      ),
                    ),
                  ),
              ],
            ),
            if (off.isNotEmpty) ...[
              const SizedBox(height: 12),
              Text('HIDDEN', style: R.eyebrow(p.muted, 0.8)),
              const SizedBox(height: 6),
              Wrap(
                runSpacing: 6,
                children: [
                  for (final k in off)
                    Opacity(opacity: 0.6, child: cell(k, badge('+', p.primary), () => _saveOrder([...on, k]))),
                ],
              ),
            ],
            const SizedBox(height: 10),
            Center(
              child: GestureDetector(
                onTap: () => setState(() => editTiles = false),
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 8),
                  decoration: BoxDecoration(color: p.primary, borderRadius: BorderRadius.circular(99)),
                  child: Text('DONE', style: R.eyebrow(p.bg, 1)),
                ),
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _toggles(Pal p) {
    final all = <String, Widget>{};
    // every tile registers by label; the saved order picks and sorts them
    void t(String glyph, String label, {bool on = false, required VoidCallback tap, VoidCallback? long}) {
      all[label] = GestureDetector(
        onTap: () {
          HapticFeedback.selectionClick();
          tap();
        },
        onLongPress: long ?? () => setState(() => editTiles = true),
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
              Text(R.label(label), maxLines: 1, overflow: TextOverflow.fade, softWrap: false, textAlign: TextAlign.center, style: R.caption(on ? p.bg : p.muted, 0.8)),
            ],
          ),
        ),
      );
    }

    bool st(String k) => states[k] ?? false;
    final bar = st('bar');

    /// Runs an accessibility action, closing the panel first so it isn't in the way.
    void sys(String a) async {
      // states may not have arrived yet on a quick tap: only a known-off bar sends
      // the user to settings; otherwise just try, and fall back if it isn't there
      if (states.isNotEmpty && !bar) {
        Native.barSettings(); // these need the Ryoku bar service
        return;
      }
      widget.onClose();
      if (!await Native.sys(a)) Native.barSettings();
    }

    void flip(String k) => setState(() => states = {...states, k: !st(k)});

    t('󰖩', 'wifi', tap: () => Native.panel('internet'));
    t('󰳎', 'data', on: st('data'), tap: () => sys('tile:mobile data|data'), long: () => Native.panel('internet'));
    t('󰂯', 'bt', tap: () => Native.panel('bluetooth'));
    t('󰀝', 'airplane', on: st('airplane'), tap: () => sys('tile:airplane|flight'));
    t(
      '󰛨',
      'torch',
      on: st('torch'),
      tap: () async {
        final on = !st('torch');
        if (await Native.torch(on)) setState(() => states = {...states, 'torch': on});
      },
    );
    t(
      '󰂛',
      'dnd',
      on: dnd,
      tap: () {
        if (!access) {
          Native.requestNotifAccess();
          return;
        }
        Native.dnd(!dnd);
        setState(() => dnd = !dnd);
      },
    );
    t(
      '󰑵',
      'rotate',
      on: st('rotate'),
      tap: () async {
        if (await Native.rotate(!st('rotate'))) flip('rotate');
      },
    );
    t(
      '󰖔',
      'night',
      on: st('night'),
      tap: () async {
        if (st('secure') && await Native.night(!st('night'))) {
          flip('night');
        } else {
          sys('tile:night light|night|eye');
        }
      },
    );
    t('󰀂', 'hotspot', tap: () => Native.panel('hotspot'));
    t('󰍎', 'location', tap: () => Native.panel('location'));
    t('󰑋', 'record', tap: () => sys('tile:screen record|record'));
    t('󰹑', 'shot', tap: () => sys('screenshot'));
    t('󰂏', 'saver', on: st('saver'), tap: () => sys('tile:battery saver|power saving|saver'));
    t('󰔎', 'dark', on: st('dark'), tap: () => sys('tile:dark'));
    t('󰕾', 'sound', tap: () => Native.panel('volume'));
    t(
      '󰂚',
      'system',
      tap: () {
        widget.onClose();
        Native.shade(); // the stock shade is one tap away for anything we lack
      },
    );
    t('󰐾', 'cast', tap: () => sys('tile:cast|screen cast|smart view|screen mirror'), long: () => Native.panel('cast'));
    t(
      '󰝚',
      'song',
      tap: () {
        widget.onClose();
        Native.panel('music');
      },
    );
    t(
      '󰒓',
      'settings',
      tap: () {
        widget.onClose();
        Native.panel('settings');
      },
    );

    return Column(
      children: [
        _network(p),
        const SizedBox(height: 8),
        if (editTiles)
          _tileEditor(p, all)
        else
          for (var r = 0; r < shown(all).length; r += 4) ...[
            if (r > 0) const SizedBox(height: 6),
            Row(
              children: [
                for (var k = r; k < r + 4; k++)
                  Expanded(child: k < shown(all).length ? all[shown(all)[k]]! : const SizedBox()),
              ],
            ),
          ],
      ],
    );
  }

  /// SIMs with carrier, type and bars; VoLTE / VoWiFi when the system shows them.
  Widget _network(Pal p) {
    final (sims, ims) = cell;
    if (sims.isEmpty) return const SizedBox.shrink();
    return Panel(
      alpha: 0.5,
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      child: Row(
        children: [
          for (final s in sims) ...[
            Text('SIM${s.slot + 1}', style: R.eyebrow(s.data ? p.primary : p.muted, 0.8)),
            const SizedBox(width: 6),
            Flexible(
              child: Text(
                s.carrier.isEmpty ? '—' : s.carrier,
                overflow: TextOverflow.ellipsis,
                style: R.mono(11, color: p.fg),
              ),
            ),
            const SizedBox(width: 6),
            CellMeter(sims: [s], ims: const [], wifi: false),
            const SizedBox(width: 14),
          ],
          const Spacer(),
          for (final t in ims)
            Padding(
              padding: const EdgeInsets.only(left: 6),
              child: Text(t, style: R.eyebrow(p.muted, 0.8)),
            ),
          const SizedBox(width: 8),
          GestureDetector(
            onTap: () => Native.sys('power'),
            child: Text('󰐥', style: R.mono(16, color: p.primary)),
          ),
        ],
      ),
    );
  }

  Widget _brightness(Pal p) {
    return Panel(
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
                  if (canBright) Native.setBrightness(v);
                },
                onChangeStart: (_) async {
                  if (!canBright) canBright = await Native.setBrightness(bright); // asks once
                },
              ),
            ),
          ),
          // auto brightness, the same switch as the stock shade's "A"
          GestureDetector(
            behavior: HitTestBehavior.opaque,
            onTap: () async {
              HapticFeedback.selectionClick();
              final on = !autoBright;
              if (await Native.setAutoBrightness(on)) {
                setState(() => autoBright = on);
              } else {
                canBright = false; // the system asked for permission first
              }
            },
            child: AnimatedContainer(
              duration: const Duration(milliseconds: 160),
              margin: const EdgeInsets.only(left: 6),
              width: 30,
              height: 30,
              alignment: Alignment.center,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: autoBright ? p.primary : p.muted.withValues(alpha: 0.18),
              ),
              child: Text('A', style: R.mono(12, color: autoBright ? p.bg : p.fg, w: FontWeight.w700)),
            ),
          ),
        ],
      ),
    );
  }

  Widget _media(Pal p, Media m) {
    Widget btn(String g, String a, {double size = 20}) => GestureDetector(
      behavior: HitTestBehavior.opaque,
      onTap: () {
        HapticFeedback.selectionClick();
        Native.media(a);
        Future.delayed(const Duration(milliseconds: 300), _load);
      },
      child: Padding(
        padding: const EdgeInsets.all(8),
        child: Text(g, style: R.mono(size, color: p.fg)),
      ),
    );
    return Panel(
      alpha: 0.6,
      padding: const EdgeInsets.all(10),
      child: Row(
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(R.radius - 3),
            child: m.art == null
                ? Container(width: 52, height: 52, color: p.primary.withValues(alpha: 0.2))
                : Image.memory(
                    m.art!,
                    width: 52,
                    height: 52,
                    fit: BoxFit.cover,
                    cacheWidth: 156,
                    gaplessPlayback: true,
                  ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  m.title,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: R.mono(13, color: p.fg, w: FontWeight.w700),
                ),
                Text(
                  m.artist,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: R.mono(11, color: p.muted),
                ),
              ],
            ),
          ),
          btn('󰒮', 'prev'),
          btn(m.playing ? '󰏤' : '󰐊', 'toggle', size: 24),
          btn('󰒭', 'next'),
        ],
      ),
    );
  }

  Widget _notifications(Pal p) {
    if (!access) {
      return Center(
        child: GestureDetector(
          onTap: Native.requestNotifAccess,
          child: Panel(
            padding: const EdgeInsets.all(18),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Mark('通知', size: 24, color: p.primary),
                const SizedBox(height: 10),
                Text(
                  'allow notification access\nto see notifications and media here',
                  textAlign: TextAlign.center,
                  style: R.mono(12, color: p.fg).copyWith(height: 1.5),
                ),
                const SizedBox(height: 12),
                Text(
                  '[ GRANT ]',
                  style: R.mono(12, color: p.primary, w: FontWeight.w700, track: 2),
                ),
              ],
            ),
          ),
        ),
      );
    }
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          children: [
            Padding(
              padding: const EdgeInsets.only(left: 6),
              child: Text(
                'Notifications',
                style: TextStyle(fontFamily: 'sans-serif', fontSize: 15, color: p.fg, fontWeight: FontWeight.w600),
              ),
            ),
            const Spacer(),
            if (notifs.any((n) => n.clearable))
              GestureDetector(
                onTap: () {
                  HapticFeedback.mediumImpact();
                  Native.notifClear();
                },
                child: Container(
                  padding: const EdgeInsets.symmetric(vertical: 7, horizontal: 14),
                  decoration: BoxDecoration(color: p.muted.withValues(alpha: 0.16), borderRadius: BorderRadius.circular(20)),
                  child: Text(
                    'Clear all',
                    style: TextStyle(fontFamily: 'sans-serif', fontSize: 13, color: p.fg, fontWeight: FontWeight.w600),
                  ),
                ),
              ),
          ],
        ),
        const SizedBox(height: 8),
        Expanded(
          child: NotifList(
            list: notifs,
            onClose: widget.onClose,
            onGone: (k) => setState(() => notifs = [for (final n in notifs) if (n.key != k) n]),
          ),
        ),
      ],
    );
  }
}
