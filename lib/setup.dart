import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'native.dart';
import 'settings.dart';
import 'theme.dart';
import 'widgets.dart';

/// First run (and Settings → Permissions & setup): every permission Strata
/// can use, why, and a tap to grant it. Each step checks itself off when the
/// user comes back from the system screen; nothing here is required to use
/// the launcher, each one turns on a part of it.
class SetupPage extends StatefulWidget {
  const SetupPage({super.key, this.firstRun = false});
  final bool firstRun;

  @override
  State<SetupPage> createState() => _SetupPageState();
}

class _SetupPageState extends State<SetupPage> with WidgetsBindingObserver {
  Map<String, bool> got = const {};

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _check();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  // back from a system screen: see what was granted
  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (s == AppLifecycleState.resumed) _check();
  }

  Future<void> _check() async {
    final g = await Native.setup();
    if (mounted) setState(() => got = g);
    // the lock was asked for and its permission has just been given: turn it on
    if (_wantLock && g['overlay'] == true && !Store.cfg.value.lock) {
      _wantLock = false;
      await Store.set(Store.cfg.value.copy(lock: true));
      await Future.delayed(const Duration(milliseconds: 50)); // prefs land before native reads them
      await Native.setLock(true);
      if (mounted) setState(() {});
    }
  }

  bool _wantLock = false;

  Future<void> _lock() async {
    if (got['overlay'] != true) {
      _wantLock = true;
      await Native.requestOverlay();
      return;
    }
    await Store.set(Store.cfg.value.copy(lock: true));
    await Future.delayed(const Duration(milliseconds: 50));
    await Native.setLock(true);
    if (mounted) setState(() {});
  }

  @override
  Widget build(BuildContext context) {
    final p = Pal.of(context);
    final pad = MediaQuery.paddingOf(context);
    final cfg = Store.cfg.value;
    final steps = <(IconData, String, String, bool, VoidCallback)>[
      (
        Icons.home_outlined,
        'Home screen',
        'Make Strata the screen you see when you press home.',
        got['home'] == true,
        Native.requestHome,
      ),
      (
        Icons.notifications_none_rounded,
        'Notifications',
        'Show your notifications on the lock screen and in the control center, with replies and actions.',
        got['notif'] == true,
        Native.requestNotifAccess,
      ),
      (
        Icons.space_bar_rounded,
        'Status bar and control center',
        'Replace the stock status bar and pull-down in every app. Strata only checks which app is in front; it never reads the screen. Find "Strata bar" in the list and turn it on.',
        got['bar'] == true,
        Native.barSettings,
      ),
      (
        Icons.lock_outline_rounded,
        'Lock screen',
        'Use the Strata lock screen, with the depth clock and widgets. Needs "display over other apps".',
        got['overlay'] == true && cfg.lock,
        _lock,
      ),
      (
        Icons.signal_cellular_alt_rounded,
        'Signal and SIMs',
        'Show carrier names, signal and the network type (4G, 5G) for each SIM.',
        got['phone'] == true,
        Native.requestPhone,
      ),
      (
        Icons.brightness_6_outlined,
        'Brightness and rotation',
        'Let the control center change brightness and auto-rotate.',
        got['write'] == true,
        Native.requestWrite,
      ),
    ];
    final done = steps.where((s) => s.$4).length;

    Widget step((IconData, String, String, bool, VoidCallback) s) {
      final (icon, title, why, ok, ask) = s;
      return InkWell(
        onTap: ok
            ? null
            : () {
                HapticFeedback.selectionClick();
                ask();
              },
        child: Padding(
          padding: const EdgeInsets.fromLTRB(18, 16, 16, 16),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Container(
                width: 40,
                height: 40,
                decoration: BoxDecoration(color: p.primary.withValues(alpha: 0.14), shape: BoxShape.circle),
                child: Icon(icon, color: p.primary, size: 21),
              ),
              const SizedBox(width: 14),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(title, style: R.sans(16.5, p.fg, w: FontWeight.w500)),
                    const SizedBox(height: 3),
                    Text(why, style: R.sans(13.5, p.muted)),
                  ],
                ),
              ),
              const SizedBox(width: 12),
              AnimatedSwitcher(
                duration: const Duration(milliseconds: 200),
                child: ok
                    ? Icon(Icons.check_circle_rounded, key: const ValueKey(1), color: p.primary, size: 26)
                    : Container(
                        key: const ValueKey(0),
                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                        decoration: BoxDecoration(color: p.primary, borderRadius: BorderRadius.circular(99)),
                        child: Text('Allow', style: R.sans(13.5, p.bg, w: FontWeight.w600)),
                      ),
              ),
            ],
          ),
        ),
      );
    }

    const adb = 'adb shell pm grant dev.hex.ryoku_mobile android.permission.WRITE_SECURE_SETTINGS';
    return Scaffold(
      backgroundColor: p.bg,
      body: ListView(
        padding: EdgeInsets.fromLTRB(16, safeTop(context) + 40, 16, pad.bottom + 24),
        children: [
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 8),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(widget.firstRun ? 'Welcome to Strata' : 'Permissions', style: R.sans(34, p.fg)),
                const SizedBox(height: 10),
                Text(
                  'Each of these turns on one part of Strata. Grant what you want now; '
                  'you can come back to this page from Settings at any time.',
                  style: R.sans(15, p.muted),
                ),
                const SizedBox(height: 18),
                // progress: how much of Strata is switched on
                ClipRRect(
                  borderRadius: BorderRadius.circular(3),
                  child: LinearProgressIndicator(
                    value: done / steps.length,
                    minHeight: 6,
                    color: p.primary,
                    backgroundColor: p.primary.withValues(alpha: 0.15),
                  ),
                ),
                const SizedBox(height: 6),
                Text('$done of ${steps.length} on', style: R.sans(12.5, p.muted)),
                const SizedBox(height: 18),
              ],
            ),
          ),
          Container(
            clipBehavior: Clip.antiAlias,
            decoration: BoxDecoration(
              color: Color.alphaBlend(p.fg.withValues(alpha: 0.05), p.bg),
              borderRadius: BorderRadius.circular(24),
            ),
            child: Column(
              children: [
                for (final (i, s) in steps.indexed) ...[
                  if (i > 0) Divider(height: 1, thickness: 1, indent: 72, color: p.fg.withValues(alpha: 0.06)),
                  step(s),
                ],
              ],
            ),
          ),
          const SizedBox(height: 22),
          // the one Android only grants from a computer
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 8),
            child: Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Icon(
                  got['secure'] == true ? Icons.check_circle_rounded : Icons.computer_rounded,
                  color: got['secure'] == true ? p.primary : p.muted,
                  size: 20,
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('Optional: night light tile', style: R.sans(14.5, p.fg, w: FontWeight.w500)),
                      const SizedBox(height: 3),
                      Text(
                        got['secure'] == true
                            ? 'Granted.'
                            : 'Android only allows this one from a computer, once, over USB debugging. '
                                  'Without it the tile opens the display settings instead.',
                        style: R.sans(13, p.muted),
                      ),
                      if (got['secure'] != true) ...[
                        const SizedBox(height: 8),
                        GestureDetector(
                          onTap: () {
                            Clipboard.setData(const ClipboardData(text: adb));
                            HapticFeedback.selectionClick();
                            ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Command copied')));
                          },
                          child: Container(
                            padding: const EdgeInsets.fromLTRB(12, 10, 12, 10),
                            decoration: BoxDecoration(
                              color: p.fg.withValues(alpha: 0.06),
                              borderRadius: BorderRadius.circular(12),
                            ),
                            child: Row(
                              children: [
                                Expanded(
                                  child: Text(adb, style: R.digits(11, color: p.fg)),
                                ),
                                const SizedBox(width: 8),
                                Icon(Icons.copy_rounded, size: 16, color: p.primary),
                              ],
                            ),
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 28),
          Center(
            child: FilledButton(
              style: FilledButton.styleFrom(
                backgroundColor: p.primary,
                foregroundColor: p.bg,
                padding: const EdgeInsets.symmetric(horizontal: 40, vertical: 14),
              ),
              onPressed: () => Navigator.of(context).maybePop(),
              child: Text(done == steps.length ? 'Done' : 'Continue', style: R.sans(16, p.bg, w: FontWeight.w600)),
            ),
          ),
        ],
      ),
    );
  }
}
