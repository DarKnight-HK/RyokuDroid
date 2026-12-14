import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'theme.dart';

/// The notification list of the control center: everything the stock shade
/// does (grouping per app, expand, actions, inline reply, swipe away, snooze,
/// per-app settings, silent section), in Ryoku's colours.
class NotifList extends StatefulWidget {
  const NotifList({
    super.key,
    required this.list,
    required this.onClose,
    required this.onGone,
  });
  final List<Notif> list;

  /// Close the control center (after opening something).
  final VoidCallback onClose;

  /// A notification was swiped away / snoozed: drop it locally at once.
  final void Function(String key) onGone;

  @override
  State<NotifList> createState() => _NotifListState();
}

class _NotifListState extends State<NotifList> {
  final open = <String>{}; // expanded groups (pkg)
  String? menu; // notification whose long-press options are showing
  String? replying; // "key#action" with the reply field open
  final reply = TextEditingController();

  @override
  void dispose() {
    reply.dispose();
    super.dispose();
  }

  /// Per-app groups, newest app first, keeping each app's order.
  List<List<Notif>> _groups(Iterable<Notif> l) {
    final m = <String, List<Notif>>{};
    for (final n in l) {
      (m[n.pkg] ??= []).add(n);
    }
    return m.values.toList();
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final loud = _groups(widget.list.where((n) => !n.silent));
    final quiet = _groups(widget.list.where((n) => n.silent));
    if (widget.list.isEmpty) {
      return Center(child: Text('No notifications', style: _sans(14, p.muted)));
    }
    return ListView(
      padding: EdgeInsets.zero,
      children: [
        for (final g in loud) _group(p, g),
        if (quiet.isNotEmpty) ...[
          Padding(
            padding: const EdgeInsets.fromLTRB(6, 10, 6, 8),
            child: Text(
              'Silent',
              style: _sans(13, p.muted, w: FontWeight.w600),
            ),
          ),
          for (final g in quiet) _group(p, g),
        ],
      ],
    );
  }

  // ---------------------------------------------------------------- group

  Widget _group(Pal p, List<Notif> g) {
    final pkg = g.first.pkg;
    final expanded = g.length == 1 || open.contains(pkg);
    final shown = expanded ? g : g.take(1);
    return Container(
      margin: const EdgeInsets.only(bottom: 8),
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: Color.alphaBlend(p.fg.withValues(alpha: 0.06), p.bg),
        borderRadius: BorderRadius.circular(22),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final (i, n) in shown.indexed) ...[
            if (i > 0)
              Divider(
                height: 1,
                thickness: 1,
                indent: 16,
                endIndent: 16,
                color: p.muted.withValues(alpha: 0.14),
              ),
            _item(p, n, header: i == 0, count: g.length, expanded: expanded),
          ],
          if (g.length > 1 && !expanded)
            _more(
              p,
              '+${g.length - 1} more from ${g.first.app}',
              () => setState(() => open.add(pkg)),
            ),
          if (g.length > 1 && expanded && open.contains(pkg))
            _more(p, 'Show less', () => setState(() => open.remove(pkg))),
        ],
      ),
    );
  }

  Widget _more(Pal p, String label, VoidCallback onTap) => InkWell(
    onTap: onTap,
    child: Padding(
      padding: const EdgeInsets.fromLTRB(60, 0, 16, 12),
      child: Text(label, style: _sans(12.5, p.primary, w: FontWeight.w600)),
    ),
  );

  // ---------------------------------------------------------------- one notification

  Widget _item(
    Pal p,
    Notif n, {
    required bool header,
    required int count,
    required bool expanded,
  }) {
    final accent = n.color != 0 && Color(n.color).a > 0
        ? Color(n.color).withValues(alpha: 1)
        : p.primary;
    final body = Padding(
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 12),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          // app icon in a tinted disc, like the stock shade
          Container(
            width: 32,
            height: 32,
            alignment: Alignment.center,
            decoration: BoxDecoration(
              shape: BoxShape.circle,
              color: accent.withValues(alpha: 0.22),
            ),
            child: n.icon == null
                ? Text(
                    n.app.characters.first.toUpperCase(),
                    style: _sans(14, accent, w: FontWeight.w700),
                  )
                : ColorFiltered(
                    colorFilter: ColorFilter.mode(accent, BlendMode.srcIn),
                    child: Image.memory(
                      n.icon!,
                      width: 18,
                      height: 18,
                      cacheWidth: 54,
                      gaplessPlayback: true,
                    ),
                  ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text.rich(
                  TextSpan(
                    children: [
                      TextSpan(
                        text: n.app,
                        style: _sans(
                          12,
                          p.fg.withValues(alpha: 0.85),
                          w: FontWeight.w600,
                        ),
                      ),
                      if (n.sub != null && n.sub!.isNotEmpty)
                        TextSpan(text: ' · ${n.sub}'),
                      TextSpan(text: ' · ${_ago(n.time)}'),
                    ],
                  ),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: _sans(12, p.muted),
                ),
                const SizedBox(height: 3),
                if (n.title.isNotEmpty)
                  Text(
                    n.title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: _sans(14.5, p.fg, w: FontWeight.w600),
                  ),
                if (n.msgs.isNotEmpty)
                  for (final (who, t)
                      in (expanded ? n.msgs : n.msgs.skip(n.msgs.length - 1)))
                    Padding(
                      padding: const EdgeInsets.only(top: 2),
                      child: Text.rich(
                        TextSpan(
                          children: [
                            if (who.isNotEmpty)
                              TextSpan(
                                text: '$who  ',
                                style: _sans(13.5, p.fg, w: FontWeight.w600),
                              ),
                            TextSpan(text: t),
                          ],
                        ),
                        maxLines: expanded ? 4 : 1,
                        overflow: TextOverflow.ellipsis,
                        style: _sans(13.5, p.fg.withValues(alpha: 0.8)),
                      ),
                    )
                else if (n.text != null && n.text!.isNotEmpty)
                  Padding(
                    padding: const EdgeInsets.only(top: 2),
                    child: Text(
                      n.text!,
                      maxLines: expanded ? 8 : 2,
                      overflow: TextOverflow.ellipsis,
                      style: _sans(
                        13.5,
                        p.fg.withValues(alpha: 0.8),
                      ).copyWith(height: 1.3),
                    ),
                  ),
                if (n.progress != null) ...[
                  const SizedBox(height: 8),
                  ClipRRect(
                    borderRadius: BorderRadius.circular(4),
                    child: LinearProgressIndicator(
                      minHeight: 4,
                      value: n.progress![2] == 1 || n.progress![1] == 0
                          ? null
                          : n.progress![0] / n.progress![1],
                      color: accent,
                      backgroundColor: accent.withValues(alpha: 0.2),
                    ),
                  ),
                ],
                if (expanded && n.picture != null) ...[
                  const SizedBox(height: 10),
                  ClipRRect(
                    borderRadius: BorderRadius.circular(14),
                    child: Image.memory(
                      n.picture!,
                      fit: BoxFit.cover,
                      gaplessPlayback: true,
                    ),
                  ),
                ],
              ],
            ),
          ),
          if (n.large != null) ...[
            const SizedBox(width: 10),
            ClipOval(
              child: Image.memory(
                n.large!,
                width: 40,
                height: 40,
                cacheWidth: 120,
                gaplessPlayback: true,
              ),
            ),
          ],
        ],
      ),
    );

    final rk = replying?.startsWith('${n.key}#') == true ? replying : null;
    final col = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        body,
        if (menu == n.key)
          _menu(p, n)
        else if (rk != null)
          _reply(p, n, int.parse(rk.split('#').last))
        else if (n.actions.isNotEmpty)
          _actions(p, n),
      ],
    );

    final tappable = InkWell(
      onTap: () {
        if (menu != null) return setState(() => menu = null);
        Native.notifOpen(n.key);
        widget.onClose();
      },
      onLongPress: () {
        HapticFeedback.mediumImpact();
        setState(() => menu = menu == n.key ? null : n.key);
      },
      child: col,
    );

    if (!n.clearable) return tappable;
    return Dismissible(
      key: ValueKey(n.key),
      onDismissed: (_) {
        Native.notifDismiss(n.key);
        widget.onGone(n.key);
      },
      child: tappable,
    );
  }

  Widget _chip(
    Pal p,
    String label,
    VoidCallback onTap, {
    bool strong = false,
  }) => Padding(
    padding: const EdgeInsets.only(right: 8),
    child: Material(
      color: strong ? p.primary : p.muted.withValues(alpha: 0.16),
      shape: const StadiumBorder(),
      child: InkWell(
        customBorder: const StadiumBorder(),
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
          child: Text(
            label,
            style: _sans(13, strong ? p.bg : p.fg, w: FontWeight.w600),
          ),
        ),
      ),
    ),
  );

  Widget _actions(Pal p, Notif n) => SingleChildScrollView(
    scrollDirection: Axis.horizontal,
    padding: const EdgeInsets.fromLTRB(60, 0, 16, 12),
    child: Row(
      children: [
        for (final (i, a) in n.actions.indexed)
          _chip(p, a.title, () {
            HapticFeedback.selectionClick();
            if (a.reply) {
              reply.clear();
              Native.ccFocus(true);
              setState(() => replying = '${n.key}#$i');
            } else {
              Native.notifAction(n.key, i);
            }
          }),
      ],
    ),
  );

  Widget _reply(Pal p, Notif n, int i) {
    void send() {
      final t = reply.text.trim();
      if (t.isEmpty) return;
      HapticFeedback.lightImpact();
      Native.notifAction(n.key, i, reply: t);
      reply.clear();
      Native.ccFocus(false);
      setState(() => replying = null);
    }

    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 10, 10),
      child: Container(
        padding: const EdgeInsets.only(left: 16),
        decoration: BoxDecoration(
          color: p.muted.withValues(alpha: 0.14),
          borderRadius: BorderRadius.circular(24),
        ),
        child: Row(
          children: [
            Expanded(
              child: TextField(
                controller: reply,
                autofocus: true,
                minLines: 1,
                maxLines: 4,
                style: _sans(14, p.fg),
                textInputAction: TextInputAction.send,
                onSubmitted: (_) => send(),
                decoration: InputDecoration(
                  isDense: true,
                  border: InputBorder.none,
                  hintText: n.actions[i].title,
                  hintStyle: _sans(14, p.muted),
                ),
              ),
            ),
            IconButton(
              onPressed: () {
                Native.ccFocus(false);
                setState(() => replying = null);
              },
              icon: Icon(Icons.close_rounded, color: p.muted, size: 20),
            ),
            IconButton(
              onPressed: send,
              icon: Icon(Icons.send_rounded, color: p.primary, size: 20),
            ),
          ],
        ),
      ),
    );
  }

  /// Long press: what the stock shade's long-press and snooze give.
  Widget _menu(Pal p, Notif n) => SingleChildScrollView(
    scrollDirection: Axis.horizontal,
    padding: const EdgeInsets.fromLTRB(60, 0, 16, 12),
    child: Row(
      children: [
        _chip(p, 'Settings', () {
          Native.notifSettings(n.pkg);
          widget.onClose();
        }),
        for (final (label, min) in const [('1 h', 60), ('8 h', 480)])
          _chip(p, 'Snooze $label', () {
            Native.notifSnooze(n.key, min);
            widget.onGone(n.key);
            setState(() => menu = null);
          }),
        if (n.clearable)
          _chip(p, 'Dismiss', strong: true, () {
            Native.notifDismiss(n.key);
            widget.onGone(n.key);
            setState(() => menu = null);
          }),
      ],
    ),
  );

  static String _ago(DateTime t) {
    final d = DateTime.now().difference(t);
    if (d.inMinutes < 1) return 'now';
    if (d.inHours < 1) return '${d.inMinutes}m';
    if (d.inDays < 1) return '${d.inHours}h';
    return '${d.inDays}d';
  }
}

/// Readable system sans for notification content; mono stays for chrome.
TextStyle _sans(double size, Color color, {FontWeight w = FontWeight.w400}) =>
    TextStyle(
      fontFamily: 'sans-serif',
      fontSize: size,
      color: color,
      fontWeight: w,
      height: 1.25,
    );
