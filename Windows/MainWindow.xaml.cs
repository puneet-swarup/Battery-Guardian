using System;
using System.ComponentModel;
using System.IO;
using System.Management;
using System.Media;
using System.Runtime.InteropServices;
using System.Speech.Synthesis;
using System.Text.Json;
using System.Windows;
using System.Windows.Threading;
using Hardcodet.Wpf.TaskbarNotification;
using Microsoft.Win32;
using System.Reflection;
using BatteryGuardian.History;
using BatteryGuardian.QuietHours;
using BatteryGuardian.ChargeLimit;
using BatteryGuardian.Signals;
using BatteryGuardian.SmartPlug;

namespace BatteryGuardian
{
    public partial class MainWindow : Window
    {
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool GetSystemPowerStatus(out SYSTEM_POWER_STATUS lpSystemPowerStatus);

        private readonly SpeechSynthesizer _speechSynthesizer;
        private readonly BatteryAlertEvaluator _evaluator = new();
        private readonly BatteryHealthService _healthService = new();
        private readonly ToastService _toastService = new();

        [StructLayout(LayoutKind.Sequential)]
        private struct SYSTEM_POWER_STATUS
        {
            public byte ACLineStatus;
            public byte BatteryFlag;
            public byte BatteryLifePercent;
            public byte SystemStatusFlag;
            public uint BatteryLifeTime;
            public uint BatteryFullLifeTime;
        }

        private const byte AC_LINE_ONLINE = 1;
        private const byte BATTERY_FLAG_CHARGING = 8;
        private const byte BATTERY_FLAG_UNKNOWN = 255;
        private const byte BATTERY_PERCENT_UNKNOWN = 255;

        private Settings _settings = null!;
        private BatteryHealthInfo? _batteryHealth;
 private SmartPlugController? _smartPlugController;
 private readonly TuyaCredentialStore _smartPlugCredStore = new TuyaCredentialStore();

 // One lock for _smartPlugController. It is created on the refresh tick and
 // disposed and nulled by the resume handler, the settings window and the
 // shutdown path, on three different threads. Without a lock two of those ran
 // at once: the controller was disposed while an evaluation was still using
 // it, the evaluation failed on a closed socket, and the reading was lost
 // with nothing said. Every create, read and dispose goes through this lock.
 private readonly object _smartPlugLock = new();

        private readonly DispatcherTimer _refreshTimer;
        private readonly DispatcherTimer _alarmTimer;

        // CHANGED: TaskbarIcon instead of WinForms.NotifyIcon
        private TaskbarIcon _notifyIcon = null!;
        private bool _highAlertActive;
        private bool _lowAlertActive;
        private bool _isExiting;

        // Set once the shutdown work has finished, so the close it raises is
        // allowed through; without it the first close is cancelled to run the
        // cut and the second one is cancelled again.
        private bool _shutdownComplete;
        private bool _closedCleanupDone;

        private string _currentAlertMessage = "";
        private readonly UpdateService _updateService = new();
        private readonly BatteryHistoryAnalyzer _historyAnalyzer = new();
        private readonly IBatteryHistoryStore _historyStore = JsonFileBatteryHistoryStore.CreateDefault();
        private readonly QuietHoursEvaluator _quietHoursEvaluator;
        private DateTime _lastHistoryWriteUtc = DateTime.MinValue;

        // History writes run on the pool now, one after another. The chain is
        // what keeps them in the order the readings were recorded; the lock
        // stops two UI ticks from swapping links underneath each other.
        private Task _historyWriteChain = Task.CompletedTask;
        private readonly object _historyWriteLock = new();

        private bool _updateCheckInProgress;
 private const int RefreshIntervalSeconds = 30;

 // The band the levels were in last time. One pair, so one band.
 private BatteryBand _band = BatteryBand.Unknown;
 private string _lastPlugLine = string.Empty;
 private bool _plugFailureNotified;
        private System.Windows.Controls.MenuItem? _snooze30Item;
        private System.Windows.Controls.MenuItem? _snooze1hItem;
        private System.Windows.Controls.MenuItem? _resumeAlertsItem;

        public MainWindow()
        {
            InitializeComponent();
            _speechSynthesizer = new SpeechSynthesizer();

            // The plug evaluation is capped below this interval on purpose; see
            // SmartPlugController.EvaluationTimeoutSeconds.
            _refreshTimer = new DispatcherTimer { Interval = TimeSpan.FromSeconds(RefreshIntervalSeconds) };
            _refreshTimer.Tick += RefreshTimer_Tick;

            _alarmTimer = new DispatcherTimer();
            _alarmTimer.Tick += AlarmTimer_Tick;
            DiagnosticLog.Write($"CTOR: _alarmTimer created. Initial interval={_alarmTimer.Interval}");

            LoadSettings();
            _quietHoursEvaluator = new QuietHoursEvaluator(
                new SettingsQuietHoursProvider(() => _settings),
                new WindowsDoNotDisturbDetector(),
                new SystemClock());

            InitializeTrayIcon();

            Loaded += MainWindow_Loaded;
            Closing += MainWindow_Closing;
            Closed += MainWindow_Closed;

            // Sleep, hibernate and shutdown. Lid close is one of these: Windows
            // turns it into a suspend or a shutdown, whichever the power plan
            // says. A lid set to "do nothing" raises nothing, and the threshold
            // rules keep working as usual.
            SystemEvents.PowerModeChanged += SystemEvents_PowerModeChanged;
            SystemEvents.SessionEnding += SystemEvents_SessionEnding;
            StateChanged += MainWindow_StateChanged;
        }

        private void InitializeTrayIcon()
        {
            _notifyIcon = new TaskbarIcon
            {
                ToolTipText = "Battery Guardian"
            };

            // Try three strategies to load the battery icon, in order of reliability.
            System.Drawing.Icon? loadedIcon = null;

            // Strategy 1: extract the icon embedded in the exe (ApplicationIcon).
            // Works in debug and self-contained single-file publishes.
            try
            {
                string? exePath = Environment.ProcessPath;
                if (!string.IsNullOrEmpty(exePath) && File.Exists(exePath))
                {
                    loadedIcon = System.Drawing.Icon.ExtractAssociatedIcon(exePath);
                }
            }
            catch { /* fall through */ }

            // Strategy 2: load from the embedded WPF pack resource.
            if (loadedIcon == null)
            {
                try
                {
                    var iconUri = new Uri("pack://application:,,,/Assets/app.ico", UriKind.Absolute);
                    var streamInfo = System.Windows.Application.GetResourceStream(iconUri);
                    if (streamInfo != null)
                    {
                        using (var stream = streamInfo.Stream)
                        using (var tempIcon = new System.Drawing.Icon(stream))
                        {
                            loadedIcon = (System.Drawing.Icon)tempIcon.Clone();
                        }
                    }
                }
                catch { /* fall through */ }
            }

            // Strategy 3: fall back to the generic Windows application icon.
            _notifyIcon.Icon = loadedIcon ?? System.Drawing.SystemIcons.Application;

            var contextMenu = new System.Windows.Controls.ContextMenu();

            var openItem = new System.Windows.Controls.MenuItem { Header = "Open" };
            openItem.Click += (s, e) => RestoreWindow();
            contextMenu.Items.Add(openItem);

            var settingsItem = new System.Windows.Controls.MenuItem { Header = "Settings" };
            settingsItem.Click += (s, e) => OpenSettingsWindow();
            contextMenu.Items.Add(settingsItem);

            contextMenu.Items.Add(new System.Windows.Controls.Separator());

            var testHighItem = new System.Windows.Controls.MenuItem { Header = "Test High Alert" };
            testHighItem.Click += (s, e) => TriggerTestAlert(high: true);
            contextMenu.Items.Add(testHighItem);

            var testLowItem = new System.Windows.Controls.MenuItem { Header = "Test Low Alert" };
            testLowItem.Click += (s, e) => TriggerTestAlert(high: false);
            contextMenu.Items.Add(testLowItem);

            var plugStatusItem = new System.Windows.Controls.MenuItem { Header = "Read Smart Plug Now" };
            plugStatusItem.ToolTip = "Asks the plug for its relay state and shows what it answered.";
            plugStatusItem.Click += async (s, e) => await ShowPlugStatusAsync();
            contextMenu.Items.Add(plugStatusItem);

            var testSleepItem = new System.Windows.Controls.MenuItem { Header = "Test Sleep Handling" };
            testSleepItem.ToolTip = "Cuts the plug, waits three seconds, puts it back, and logs what happened.";
            testSleepItem.Click += async (s, e) => await TestSleepHandlingAsync();
            contextMenu.Items.Add(testSleepItem);

            contextMenu.Items.Add(new System.Windows.Controls.Separator());

            var diagItem = new System.Windows.Controls.MenuItem { Header = "Open Diagnostic Log" };
            diagItem.Click += (s, e) =>
            {
                try
                {
                    System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                    {
                        FileName = DiagnosticLog.GetLogPath(),
                        UseShellExecute = true
                    });
                }
                catch { }
            };
            contextMenu.Items.Add(diagItem);

            var historyItem = new System.Windows.Controls.MenuItem { Header = "Battery History & Trends" };
            historyItem.Click += (s, e) => ShowHistorySummary();
            contextMenu.Items.Add(historyItem);

            var chargeLimitItem = new System.Windows.Controls.MenuItem { Header = "Set Charge Limit..." };
            chargeLimitItem.Click += (s, e) => ShowChargeLimitDialog();
            contextMenu.Items.Add(chargeLimitItem);

            contextMenu.Items.Add(new System.Windows.Controls.Separator());

            _snooze30Item = new System.Windows.Controls.MenuItem
            {
                Header = "Snooze 30 minutes",
                ToolTip = "Silences alerts. Smart plug control keeps running."
            };
            _snooze30Item.Click += (s, e) => Snooze(TimeSpan.FromMinutes(30));
            contextMenu.Items.Add(_snooze30Item);

            _snooze1hItem = new System.Windows.Controls.MenuItem
            {
                Header = "Snooze 1 hour",
                ToolTip = "Silences alerts. Smart plug control keeps running."
            };
            _snooze1hItem.Click += (s, e) => Snooze(TimeSpan.FromHours(1));
            contextMenu.Items.Add(_snooze1hItem);

            _resumeAlertsItem = new System.Windows.Controls.MenuItem { Header = "Resume Alerts" };
            _resumeAlertsItem.Click += (s, e) => CancelSnooze();
            contextMenu.Items.Add(_resumeAlertsItem);

            contextMenu.Items.Add(new System.Windows.Controls.Separator());

            var aboutItem = new System.Windows.Controls.MenuItem { Header = "About Battery Guardian" };
            aboutItem.Click += (s, e) => OpenAboutWindow();
            contextMenu.Items.Add(aboutItem);
            
            contextMenu.Items.Add(new System.Windows.Controls.Separator());

            var updateItem = new System.Windows.Controls.MenuItem { Header = "Check for Updates" };
            updateItem.Click += async (s, e) => await CheckForUpdatesAsync(manualCheck: true);
            contextMenu.Items.Add(updateItem);

            contextMenu.Items.Add(new System.Windows.Controls.Separator());

            var exitItem = new System.Windows.Controls.MenuItem { Header = "Exit" };
            exitItem.Click += (s, e) => { _isExiting = true; Close(); };
            contextMenu.Items.Add(exitItem);

            _notifyIcon.ContextMenu = contextMenu;
            _notifyIcon.TrayMouseDoubleClick += (s, e) => RestoreWindow();
        }

        /// <summary>
        /// Opens the battery report. It used to be a message box, which showed the
        /// numbers as a wall of text and made the app's whole point invisible.
        /// </summary>
        private void ShowHistorySummary()
        {
            try
            {
                var stats = _historyAnalyzer.Analyze(
                    _historyStore.GetAll(),
                    _settings.IdealZoneHighPercent,
                    _settings.IdealZoneLowPercent);

                var report = new ReportWindow(stats, _settings.IdealZoneLowPercent, _settings.IdealZoneHighPercent)
                {
                    Owner = this,
                };
                report.ShowDialog();
            }
            catch (Exception ex)
            {
                DiagnosticLog.WriteException("ShowHistorySummary", ex);
            }
        }

        /// <summary>
        /// Detects a vendor charge-limit interface and, if found, asks the user
        /// for a target percentage and applies it. If none is available, explains
        /// why rather than failing silently.
        /// </summary>
        private void ShowChargeLimitDialog()
        {
            try
            {
                var factory = new ChargeLimitControllerFactory();
                var capability = factory.Describe();

                if (!capability.IsSupported)
                {
                    System.Windows.MessageBox.Show(
                        capability.UnsupportedReason +
                        "\n\nCharge limits are a firmware feature offered by some laptop vendors " +
                        "(Lenovo, Dell, ASUS). If your laptop supports one, install the vendor's " +
                        "power-management driver and reopen this dialog.",
                        "Charge Limit Unavailable",
                        System.Windows.MessageBoxButton.OK,
                        System.Windows.MessageBoxImage.Information);
                    return;
                }

                var controller = factory.GetAvailableController();
                if (controller == null)
                {
                    System.Windows.MessageBox.Show("No charge-limit controller is currently available.",
                        "Charge Limit", System.Windows.MessageBoxButton.OK, System.Windows.MessageBoxImage.Warning);
                    return;
                }

                var input = PromptForChargeLimit(capability);
                if (input == null) return;

                var result = controller.SetLimitPercent(input.Value);
                System.Windows.MessageBox.Show(
                    result.Message,
                    result.Success ? "Charge Limit Applied" : "Charge Limit Failed",
                    System.Windows.MessageBoxButton.OK,
                    result.Success ? System.Windows.MessageBoxImage.Information : System.Windows.MessageBoxImage.Warning);

                if (result.Success)
                {
                    _settings.LastAppliedChargeLimitPercent = input.Value;
                    SaveSettings(_settings);
                }
            }
            catch (Exception ex)
            {
                DiagnosticLog.WriteException("ShowChargeLimitDialog", ex);
            }
        }

        /// <summary>
        /// Prompts for a charge limit percentage. Returns null if the user cancels
        /// or enters an invalid value.
        /// </summary>
        private int? PromptForChargeLimit(ChargeLimitCapability capability)
        {
            int current = capability.CurrentLimitPercent ?? _settings.LastAppliedChargeLimitPercent;
            if (current < ChargeLimitControllerBase.MinLimitPercent)
                current = ChargeLimitControllerBase.MaxLimitPercent;

            var window = new Window
            {
                Title = $"Set Charge Limit ({capability.VendorName})",
                Width = 380,
                Height = 200,
                WindowStartupLocation = WindowStartupLocation.CenterOwner,
                Owner = this,
                ResizeMode = ResizeMode.NoResize,
                Background = System.Windows.Media.Brushes.WhiteSmoke
            };

            var panel = new System.Windows.Controls.StackPanel { Margin = new Thickness(20) };
            panel.Children.Add(new System.Windows.Controls.TextBlock
            {
                Text = $"Set the battery charge limit to a value between " +
                       $"{ChargeLimitControllerBase.MinLimitPercent}% and " +
                       $"{ChargeLimitControllerBase.MaxLimitPercent}%.",
                TextWrapping = TextWrapping.Wrap,
                Margin = new Thickness(0, 0, 0, 12)
            });

            var box = new System.Windows.Controls.TextBox
            {
                Text = current.ToString(),
                Padding = new Thickness(4),
                Margin = new Thickness(0, 0, 0, 16)
            };
            panel.Children.Add(box);

            int? result = null;

            var okButton = new System.Windows.Controls.Button
            {
                Content = "Apply",
                Width = 100,
                Height = 30,
                HorizontalAlignment = System.Windows.HorizontalAlignment.Right
            };
            okButton.Click += (s, e) =>
            {
                if (int.TryParse(box.Text, out int value) &&
                    value >= ChargeLimitControllerBase.MinLimitPercent &&
                    value <= ChargeLimitControllerBase.MaxLimitPercent)
                {
                    result = value;
                    window.DialogResult = true;
                    window.Close();
                }
                else
                {
                    System.Windows.MessageBox.Show(
                        $"Please enter a whole number between " +
                        $"{ChargeLimitControllerBase.MinLimitPercent} and " +
                        $"{ChargeLimitControllerBase.MaxLimitPercent}.",
                        "Invalid Input", System.Windows.MessageBoxButton.OK, System.Windows.MessageBoxImage.Warning);
                }
            };
            panel.Children.Add(okButton);

            window.Content = panel;
            window.ShowDialog();

            return result;
        }

        private void OpenAboutWindow()
        {
            var about = new AboutWindow { Owner = this };
            about.ShowDialog();
        }

        /// <summary>
        /// Returns true if the user has snoozed alerts and the snooze window is still active.
        /// If the snooze has just expired, clears it and resets alert state so new alerts can fire.
        /// </summary>
        private bool IsSnoozed()
        {
            if (!_settings.SnoozedUntilUtc.HasValue) return false;

            if (DateTime.UtcNow >= _settings.SnoozedUntilUtc.Value)
            {
                // Snooze expired — clear it, reset alert state, allow new alerts.
                _settings.SnoozedUntilUtc = null;
                SaveSettings(_settings);

                _highAlertActive = false;
                _lowAlertActive = false;
                _currentAlertMessage = "";
                _alarmTimer.Stop();
                return false;
            }

            return true;
        }

        /// <summary>
        /// Suppresses all alerts for the given duration and immediately silences any active alert.
        /// </summary>
        private void Snooze(TimeSpan duration)
        {
            _settings.SnoozedUntilUtc = DateTime.UtcNow.Add(duration);
            SaveSettings(_settings);

            // Immediately silence any active alert
            _highAlertActive = false;
            _lowAlertActive = false;
            _currentAlertMessage = "";
            _alarmTimer.Stop();

            UpdateSnoozeMenuState();
            RefreshBatteryStatus(); // refresh tooltip immediately
        }

        /// <summary>
        /// Clears the snooze and allows alerts to fire on the next evaluation.
        /// </summary>
        private void CancelSnooze()
        {
            _settings.SnoozedUntilUtc = null;
            SaveSettings(_settings);

            _highAlertActive = false;
            _lowAlertActive = false;

            UpdateSnoozeMenuState();
            RefreshBatteryStatus();
        }

        /// <summary>
        /// Enables/disables the snooze/resume menu items based on the current state.
        /// </summary>
        private void UpdateSnoozeMenuState()
        {
            bool snoozed = _settings.SnoozedUntilUtc.HasValue &&
                           DateTime.UtcNow < _settings.SnoozedUntilUtc.Value;

            if (_snooze30Item != null) _snooze30Item.IsEnabled = !snoozed;
            if (_snooze1hItem != null) _snooze1hItem.IsEnabled = !snoozed;

            if (_resumeAlertsItem != null)
            {
                _resumeAlertsItem.IsEnabled = snoozed;
                if (snoozed && _settings.SnoozedUntilUtc.HasValue)
                {
                    var remaining = _settings.SnoozedUntilUtc.Value - DateTime.UtcNow;
                    int minutesLeft = Math.Max(1, (int)Math.Ceiling(remaining.TotalMinutes));
                    _resumeAlertsItem.Header = $"Resume Alerts ({minutesLeft} min left)";
                }
                else
                {
                    _resumeAlertsItem.Header = "Resume Alerts";
                }
            }
        }

        private async Task CheckForUpdatesAsync(bool manualCheck)
        {
            if (_updateCheckInProgress) return;
            _updateCheckInProgress = true;

            try
            {
                if (!manualCheck && !UpdateService.IsCheckDue(
                        _settings.CheckForUpdatesAutomatically,
                        _settings.LastUpdateCheckUtc,
                        DateTime.UtcNow))
                {
                    return;
                }

                Version? currentVersion = GetCurrentVersion();
                if (currentVersion == null) return;

                UpdateInfo? update = await _updateService.CheckForUpdateAsync(currentVersion);

                _settings.LastUpdateCheckUtc = DateTime.UtcNow;
                SaveSettings(_settings);

                if (update != null)
                {
                    var result = System.Windows.MessageBox.Show(
                        $"A new version of Battery Guardian is available.\n\n" +
                        $"Current: {currentVersion}\n" +
                        $"Latest:  {update.LatestVersion}\n\n" +
                        $"Open the download page?",
                        "Update Available",
                        System.Windows.MessageBoxButton.YesNo,
                        System.Windows.MessageBoxImage.Information);

                    if (result == System.Windows.MessageBoxResult.Yes && !string.IsNullOrEmpty(update.ReleaseUrl))

                        if (result == MessageBoxResult.Yes && !string.IsNullOrEmpty(update.ReleaseUrl))
                    {
                        System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo
                        {
                            FileName = update.ReleaseUrl,
                            UseShellExecute = true
                        });
                    }
                }
                else if (manualCheck)
                {
                    System.Windows.MessageBox.Show("You are already running the latest version.",
                        "No Updates",
                        MessageBoxButton.OK,
                        MessageBoxImage.Information);
                }
            }
            catch
            {
                if (manualCheck)
                {
                    System.Windows.MessageBox.Show("Could not check for updates right now. Please try again later.",
                        "Update Check Failed",
                        MessageBoxButton.OK,
                        MessageBoxImage.Warning);
                }
            }
            finally
            {
                _updateCheckInProgress = false;
            }
        }

        private static Version? GetCurrentVersion()
        {
            try
            {
                var asm = System.Reflection.Assembly.GetExecutingAssembly();
                var fileVersion = System.Diagnostics.FileVersionInfo.GetVersionInfo(asm.Location).FileVersion;
                if (!string.IsNullOrEmpty(fileVersion) && Version.TryParse(fileVersion, out var v))
                    return v;
            }
            catch { }

            // Fallback if FileVersionInfo fails
            return System.Reflection.Assembly.GetExecutingAssembly().GetName().Version;
        }

        private void RestoreWindow()
        {
            Show();
            WindowState = WindowState.Normal;
            Activate();
        }

        private void MainWindow_StateChanged(object? sender, EventArgs e)
        {
            if (WindowState == WindowState.Minimized) Hide();
        }

        private void MainWindow_Closing(object? sender, CancelEventArgs e)
        {
            if (!_isExiting) { e.Cancel = true; Hide(); return; }

            // Exit now cuts the plug before the process goes away, and that cut
            // is awaited. The close is held open for it and repeated once the
            // work is done. Without this, choosing Exit ended the process with
            // the charger still switched on: the cut lived only in the sleep
            // path, and nothing on the exit path ever switched anything.
            if (!_shutdownComplete)
            {
                e.Cancel = true;
                _ = FinishShutdownAsync("exit");
            }
        }

        /// <summary>
        /// Runs the shutdown path and then closes the window for real.
        /// </summary>
        private async Task FinishShutdownAsync(string reason)
        {
            try
            {
                await ShutdownAsync(reason);
            }
            catch (Exception ex)
            {
                DiagnosticLog.WriteException("FinishShutdownAsync", ex);
            }
            finally
            {
                _shutdownComplete = true;
                // Close even when the cut failed: an app that will not exit is
                // worse than a plug left on.
                Dispatcher.BeginInvoke(new Action(Close));
            }
        }

        /// <summary>
        /// The one shutdown path: cut the plug, let the queued history write
        /// finish and release the controller. Reached from Exit and from session
        /// end.
        /// </summary>
        /// <remarks>
        /// A session end never raises <c>Closed</c> - Windows tears the process
        /// down - so the cleanup that lived there ran on Exit only, while the
        /// cut that lived in the sleep path was fired and forgotten on a thread
        /// that was killed with the process. A shutdown or a log-off therefore
        /// left the charger switched on. Both paths come through here now.
        /// </remarks>
        private async Task ShutdownAsync(string reason)
        {
            DiagnosticLog.WriteAlways($"SHUTDOWN ({reason}): starting.");

            SmartPlugController? controller = DetachSmartPlugController();

            if (controller == null)
            {
                DiagnosticLog.WriteAlways($"SHUTDOWN ({reason}): no controller - nothing to cut.");
            }
            else if (!SmartPlugSleepPolicy.ShouldSwitchOff(_settings.SmartPlugEnabled, _settings.SmartPlugOffWhenSleeping))
            {
                DiagnosticLog.WriteAlways($"SHUTDOWN ({reason}): not cutting - feature or plug control is off.");
            }
            else
            {
                // One attempt, short timeout, verified: a shutdown gives the app
                // a few seconds at most, and a cut nobody checked is exactly the
                // state that left the charger running overnight.
                await CutAndVerifyAsync(controller, $"SHUTDOWN ({reason})", TimeSpan.FromSeconds(3));
            }

            if (controller != null)
            {
                // Off the calling thread: Dispose closes the socket and waits
                // for the teardown to finish.
                await Task.Run(() =>
                {
                    try
                    {
                        controller.Dispose();
                    }
                    catch (Exception ex)
                    {
                        DiagnosticLog.WriteException("Shutdown.Dispose", ex);
                    }
                });
            }

            // The history append runs on the pool now, so wait for what is
            // already queued: otherwise the flush below could be overtaken by an
            // append still in flight and the last reading would be lost.
            Task pending;
            lock (_historyWriteLock) { pending = _historyWriteChain; }
            await Task.WhenAny(pending, Task.Delay(TimeSpan.FromSeconds(2)));

            _historyStore.Flush();
            DiagnosticLog.WriteAlways($"SHUTDOWN ({reason}): done.");
        }

        private void MainWindow_Loaded(object sender, RoutedEventArgs e)
        {
            DiagnosticLog.Enabled = _settings.DiagnosticLoggingEnabled;

            // Rotated, not cleared. The previous run stays as diagnostic.log.1,
            // so a crash - or a sleep cut that never landed - can still be
            // investigated after the restart that followed it. Rotated whether
            // or not logging is enabled, because the always-on lines written by
            // the sleep and shutdown paths land in this file regardless.
            DiagnosticLog.Rotate();
            if (DiagnosticLog.Enabled)
            {
                DiagnosticLog.Write("=== App STARTED ===");
            }

            EnsureStartup();
            LoadBatteryHealth();
            RefreshBatteryStatus();
            _refreshTimer.Start();
            _ = CheckForUpdatesAsync(manualCheck: false);

            // Nothing is restored on startup: the first evaluation above already
            // read the live state and decided from it.
            UpdateSnoozeMenuState();
        }

        private void MainWindow_Closed(object? sender, EventArgs e)
        {
            RunClosedCleanup();
        }

        /// <summary>
        /// Stops the timers, flushes what is buffered and releases the tray icon
        /// and the speech engine.
        /// </summary>
        /// <remarks>
        /// Safe to run twice: a session end calls it directly because Windows
        /// never raises Closed there, and Closed may still follow. Without the
        /// guard the second pass would dispose an icon and a speech engine that
        /// are already gone.
        /// </remarks>
        private void RunClosedCleanup()
        {
            if (_closedCleanupDone) return;
            _closedCleanupDone = true;

            DiagnosticLog.Write("=== App CLOSED ===");

            SystemEvents.PowerModeChanged -= SystemEvents_PowerModeChanged;
            SystemEvents.SessionEnding -= SystemEvents_SessionEnding;

            _refreshTimer.Stop();
            _alarmTimer.Stop();
            _historyStore.Flush();
            _notifyIcon?.Dispose();
            _speechSynthesizer.Dispose();
            // Do NOT dispose _warningIcon — it's a shared system icon.
        }

        private void RefreshTimer_Tick(object? sender, EventArgs e)
        {
            RefreshBatteryStatus();

            // The check throttles itself to once a day, so this is a no-op on
            // almost every tick. Without it a tray app that runs for weeks only
            // ever checked at startup.
            _ = CheckForUpdatesAsync(manualCheck: false);
        }

        private void AlarmTimer_Tick(object? sender, EventArgs e)
        {
            DiagnosticLog.Write($"AlarmTimer_Tick FIRED. " +
                                $"highActive={_highAlertActive}, lowActive={_lowAlertActive}, " +
                                $"msg='{_currentAlertMessage}'");

            if (_highAlertActive || _lowAlertActive)
            {
                if (!string.IsNullOrEmpty(_currentAlertMessage))
                {
                    try
                    {
                        ShowToastNotification("Battery Guardian (Reminder)", _currentAlertMessage);
                        DiagnosticLog.Write("AlarmTimer_Tick: toast shown");
                    }
                    catch (Exception ex)
                    {
                        DiagnosticLog.WriteException("AlarmTimer_Tick.ShowToastNotification", ex);
                    }

                    PlayAudibleAlert(_currentAlertMessage);
                    DiagnosticLog.Write("AlarmTimer_Tick: audible alert dispatched");
                }
                else
                {
                    DiagnosticLog.Write("AlarmTimer_Tick: alert active but message is EMPTY");
                }
            }
            else
            {
                DiagnosticLog.Write("AlarmTimer_Tick: no alert active, stopping timer");
                _alarmTimer.Stop();
                _currentAlertMessage = "";
            }
        }

        private void RefreshButton_Click(object sender, RoutedEventArgs e) => RefreshBatteryStatus();

        private void SettingsButton_Click(object sender, RoutedEventArgs e) => OpenSettingsWindow();

        private void TriggerTestAlert(bool high)
        {
            if (high)
            {
                _highAlertActive = false;
                string message = $"TEST: Battery is at {_settings.HighBatteryThreshold}%. Consider unplugging the charger.";
                _currentAlertMessage = message;
                ShowToastNotification("Battery Guardian (Test)", message);
                SystemSounds.Beep.Play();
                _speechSynthesizer.SpeakAsync(message);
                _highAlertActive = true;
                StartAlarmTimerIfNeeded(forceRestart: true);
            }
            else
            {
                _lowAlertActive = false;
                string message = $"TEST: Battery is low at {_settings.LowBatteryThreshold}%. Please connect the charger.";
                _currentAlertMessage = message;
                ShowToastNotification("Battery Guardian (Test)", message);
                SystemSounds.Beep.Play();
                _speechSynthesizer.SpeakAsync(message);
                _lowAlertActive = true;
                StartAlarmTimerIfNeeded(forceRestart: true);
            }
        }

        // ------- Settings & Startup Logic -------

        private string GetSettingsPath()
        {
            string appDataFolder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "BatteryGuardian");
            if (!Directory.Exists(appDataFolder)) Directory.CreateDirectory(appDataFolder);
            return Path.Combine(appDataFolder, "Settings.json");
        }

        private void LoadSettings()
        {
            string settingsPath = GetSettingsPath();
            if (!File.Exists(settingsPath))
            {
                _settings = new Settings();
                SaveSettings(_settings);
                return;
            }

            // A settings file can be truncated by a crash or a full disk, and the
            // old code let that exception escape: the app then failed on every
            // launch with no way back except deleting the file by hand. Keep the
            // unreadable copy, start from defaults, and say so in the log.
            try
            {
                string json = File.ReadAllText(settingsPath);
                _settings = JsonSerializer.Deserialize<Settings>(json) ?? new Settings();
            }
            catch (Exception ex)
            {
                DiagnosticLog.WriteAlways($"SETTINGS: could not read {settingsPath}: {ex.Message}");
                TryPreserveUnreadableSettings(settingsPath);
                _settings = new Settings();
                SaveSettings(_settings);
            }
        }

        /// <summary>
        /// Keeps the unreadable file beside the new one so the user can send it in a
        /// bug report rather than losing it.
        /// </summary>
        private static void TryPreserveUnreadableSettings(string settingsPath)
        {
            try
            {
                string broken = settingsPath + ".unreadable";
                File.Copy(settingsPath, broken, overwrite: true);
                DiagnosticLog.WriteAlways($"SETTINGS: kept a copy at {broken}");
            }
            catch (Exception ex)
            {
                DiagnosticLog.WriteException("TryPreserveUnreadableSettings", ex);
            }
        }

        private void SaveSettings(Settings settings)
        {
            string settingsPath = GetSettingsPath();
            string json = JsonSerializer.Serialize(settings, new JsonSerializerOptions { WriteIndented = true });

            // Write beside the target and swap, so a crash mid-write cannot leave a
            // half-written file - which is what made the read above fail in the
            // first place.
            string tempPath = settingsPath + ".tmp";
            File.WriteAllText(tempPath, json);
            File.Move(tempPath, settingsPath, overwrite: true);
        }

        private async void OpenSettingsWindow()
        {
            var settingsWindow = new SettingsWindow(_settings) { Owner = this };
            if (settingsWindow.ShowDialog() != true) return;

            _settings = settingsWindow.Settings;
            SaveSettings(_settings);

            // The controller caches its configuration; without this a change
            // to the plug settings only took effect after a restart.
            //
            // Awaited, and off the UI thread. Disposing the controller closes
            // its socket, and TuyaSmartPlug.Dispose waits for that teardown to
            // finish: called inline here it froze this window - the whole UI
            // thread - for as long as the plug took to answer, which on an
            // unplugged plug was the full socket timeout.
            await DisposeSmartPlugControllerAsync("settings changed");

            _highAlertActive = false;
            _lowAlertActive = false;
            _currentAlertMessage = "";
            _alarmTimer.Stop();
            RefreshBatteryStatus();
        }

        private void EnsureStartup()
        {
            try
            {
                string exePath = System.Diagnostics.Process.GetCurrentProcess().MainModule?.FileName ?? "";
                if (!string.IsNullOrEmpty(exePath))
                {
                    RegistryKey? key = Registry.CurrentUser.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Run", true);
                    if (key != null)
                    {
                        // Only write when the value differs. Rewriting the same
                        // path on every launch was a needless registry write at
                        // every start-up: it wakes every registry watcher, and it
                        // made the app look like it had changed the entry even on
                        // the launches where it had nothing new to say. Compared
                        // case-insensitively because Windows paths are.
                        string? current = key.GetValue("BatteryGuardian") as string;
                        if (!string.Equals(current, exePath, StringComparison.OrdinalIgnoreCase))
                        {
                            key.SetValue("BatteryGuardian", exePath);
                        }
                        key.Close();
                    }
                }
            }
            catch { }
        }

        // ------- Battery Health -------

        private void LoadBatteryHealth()
        {
            _batteryHealth = _healthService.GetBatteryHealth();

            if (_batteryHealth == null)
            {
                BatteryHealthText.Text = "Battery health: Unavailable";
                return;
            }

            BatteryHealthText.Text =
                $"Battery health: {_batteryHealth.HealthPercent}% ({_batteryHealth.HealthLabel}) — " +
                $"{_batteryHealth.FullChargeCapacityMwh:N0} / {_batteryHealth.DesignCapacityMwh:N0} mWh";
        }

        // ------- Battery Logic -------

        // CHANGED: no-op — we no longer draw the tray icon manually
        private void UpdateTrayIcon(int percentage)
        {
            // Stage A: static icon. Dynamic icons will be added in a later stage if desired.
        }

        private void RefreshBatteryStatus()
        {
            if (!GetSystemPowerStatus(out SYSTEM_POWER_STATUS status))
            {
                BatteryPercentageText.Text = "Battery: N/A";
                ChargingStatusText.Text = "Status: Unable to read power status";
                EstimatedTimeText.Text = "";
                LastUpdatedText.Text = $"Last updated: {DateTime.Now:T}";
                return;
            }

            bool isOnAcPower = status.ACLineStatus == AC_LINE_ONLINE;
            bool isCharging = isOnAcPower && (status.BatteryFlag & BATTERY_FLAG_CHARGING) == BATTERY_FLAG_CHARGING;

            string percentageText = status.BatteryLifePercent == BATTERY_PERCENT_UNKNOWN
                ? "Battery: N/A"
                : $"Battery: {status.BatteryLifePercent}%";

            string statusText;
            if (status.BatteryFlag == BATTERY_FLAG_UNKNOWN) statusText = "Status: Unknown";
            else if (isCharging) statusText = "Status: Charging";
            else if (isOnAcPower) statusText = "Status: Plugged In (Not Charging)";
            else statusText = "Status: Not Charging";

            BatteryPercentageText.Text = percentageText;
            ChargingStatusText.Text = statusText;
            LastUpdatedText.Text = $"Last updated: {DateTime.Now:T}";
            EstimatedTimeText.Text = BuildEstimatedTimeText(status, isOnAcPower, isCharging);

            if (status.BatteryLifePercent != BATTERY_PERCENT_UNKNOWN)
            {
                // CHANGED: ToolTipText instead of Text
                string chargeWord = isCharging ? "Charging" : (isOnAcPower ? "Plugged In" : "Not Charging");
                string timeHint = "";
                if (!isOnAcPower)
                {
                    string remaining = GetBestTimeRemaining(status);
                    if (!string.IsNullOrEmpty(remaining)) timeHint = $" ~{remaining} left";
                }
                else if (isCharging)
                {
                    string toFull = FormatTimeSpan(status.BatteryFullLifeTime);
                    if (!string.IsNullOrEmpty(toFull)) timeHint = $" ~{toFull} to full";
                }

                string snoozeSuffix = "";
                if (_settings.SnoozedUntilUtc.HasValue && DateTime.UtcNow < _settings.SnoozedUntilUtc.Value)
                {
                    var remaining = _settings.SnoozedUntilUtc.Value - DateTime.UtcNow;
                    int minutesLeft = Math.Max(1, (int)Math.Ceiling(remaining.TotalMinutes));
                    snoozeSuffix = $" [Snoozed {minutesLeft}m]";
                }

                string tooltip = $"Battery Guardian - {status.BatteryLifePercent}% ({chargeWord}){timeHint}{snoozeSuffix}";
                if (tooltip.Length > 63) tooltip = tooltip.Substring(0, 60) + "...";
                _notifyIcon.ToolTipText = tooltip;

                RecordHistory(status.BatteryLifePercent, isOnAcPower);

                // One reading, classified once per pair of levels. The alerts
                // and the plug no longer compare percentages themselves.
                // One pair of levels for everything. The alerts and the plug used
                // to hold their own, which is how a reading could alert at 95 and
                // leave the charger running.
                ThresholdSignal signal = ThresholdMonitor.Evaluate(
                    status.BatteryLifePercent, true,
                    new ThresholdPair(_settings.HighBatteryThreshold, _settings.LowBatteryThreshold),
                    _band);
                _band = signal.Band;

                // A band change is the interesting moment; without this line a
                // crossing that does nothing leaves no evidence at all.
                if (signal.Changed)
                {
                    DiagnosticLog.WriteAlways(
                        $"BAND: {signal.Previous} -> {signal.Band} at {status.BatteryLifePercent}% " +
                        $"(onAc={isOnAcPower})");
                }

                EvaluateAlerts(status.BatteryLifePercent, signal.Band, isOnAcPower);
                _ = EvaluateSmartPlugAsync(signal.Band);
            }
            else
            {
                EstimatedTimeText.Text = "";
            }
        }

        private string FormatTimeSpan(uint seconds)
        {
            if (seconds == 0 || seconds == uint.MaxValue) return "";
            if (seconds > 360_000) return "";
            var ts = TimeSpan.FromSeconds(seconds);
            if (ts.TotalHours >= 1) return $"{(int)ts.TotalHours}h {ts.Minutes}m";
            return $"{ts.Minutes}m";
        }

        private uint? GetEstimatedRunTimeFromWmi()
        {
            var sw = System.Diagnostics.Stopwatch.StartNew();
            try
            {
                using (var searcher = new ManagementObjectSearcher("SELECT EstimatedRunTime FROM Win32_Battery"))
                {
                    foreach (ManagementObject queryObj in searcher.Get())
                    {
                        var runTime = (uint)queryObj["EstimatedRunTime"];
                        if (runTime > 0 && runTime < 6000)
                        {
                            DiagnosticLog.Write($"WMI: returned {runTime} min in {sw.ElapsedMilliseconds}ms");
                            return runTime;
                        }
                    }
                }
                DiagnosticLog.Write($"WMI: no valid value in {sw.ElapsedMilliseconds}ms");
            }
            catch (Exception ex)
            {
                DiagnosticLog.WriteException("GetEstimatedRunTimeFromWmi", ex);
            }
            return null;
        }

        private string GetBestTimeRemaining(SYSTEM_POWER_STATUS status)
        {
            string native = FormatTimeSpan(status.BatteryLifeTime);
            if (!string.IsNullOrEmpty(native)) return native;

            uint? wmiMinutes = GetEstimatedRunTimeFromWmi();
            if (wmiMinutes.HasValue) return FormatTimeSpan(wmiMinutes.Value * 60);

            return "";
        }

        private string BuildEstimatedTimeText(SYSTEM_POWER_STATUS status, bool isOnAcPower, bool isCharging)
        {
            if (isCharging)
            {
                string toFull = FormatTimeSpan(status.BatteryFullLifeTime);
                return string.IsNullOrEmpty(toFull) ? "Time to full: Calculating..." : $"Time to full: {toFull}";
            }

            if (isOnAcPower) return "";

            string remaining = GetBestTimeRemaining(status);
            return string.IsNullOrEmpty(remaining) ? "Time remaining: Calculating..." : $"Time remaining: {remaining}";
        }

        private void EvaluateAlerts(int batteryPercent, BatteryBand band, bool isOnAcPower)
        {
            DiagnosticLog.Write($"EvaluateAlerts: batteryPercent={batteryPercent}, " +
                    $"band={band}, isOnAcPower={isOnAcPower}, " +
                    $"highActive={_highAlertActive}, lowActive={_lowAlertActive}");

            if (IsSnoozed())
            {
                // While snoozed, suppress all alerts. The tooltip still updates via RefreshBatteryStatus.
                UpdateSnoozeMenuState();
                return;
            }

            AlertState newState = _evaluator.Evaluate(batteryPercent, band, isOnAcPower);

            if (newState.HighAlertShouldBeActive && !_highAlertActive)
            {
                _highAlertActive = true;
                _currentAlertMessage = newState.HighAlertMessage;
                ShowToastNotification("Battery Guardian", newState.HighAlertMessage);
                PlayAudibleAlert(newState.HighAlertMessage);
                StartAlarmTimerIfNeeded(forceRestart: true);
            }
            else if (!newState.HighAlertShouldBeActive && _highAlertActive)
            {
                _highAlertActive = false;
                if (!_lowAlertActive) _currentAlertMessage = "";
            }

            if (newState.LowAlertShouldBeActive && !_lowAlertActive)
            {
                _lowAlertActive = true;
                _currentAlertMessage = newState.LowAlertMessage;
                ShowToastNotification("Battery Guardian", newState.LowAlertMessage);
                PlayAudibleAlert(newState.LowAlertMessage);
                StartAlarmTimerIfNeeded(forceRestart: true);
            }
            else if (!newState.LowAlertShouldBeActive && _lowAlertActive)
            {
                _lowAlertActive = false;
                if (!_highAlertActive) _currentAlertMessage = "";
            }

            if (_highAlertActive || _lowAlertActive)
            {
                StartAlarmTimerIfNeeded();
            }
            else
            {
                _alarmTimer.Stop();
                _currentAlertMessage = "";
            }

            UpdateSnoozeMenuState();

            DiagnosticLog.Write($"EvaluateAlerts END: highActive={_highAlertActive}, " +
                    $"lowActive={_lowAlertActive}, timerEnabled={_alarmTimer.IsEnabled}");
        }

        /// <summary>
        /// Plays the audible portion of an alert (beep + speech) unless quiet
        /// hours or Windows Focus Assist currently suppress sound. Visual
        /// notification is always handled separately by the caller.
        /// </summary>
        /// <summary>
        /// Records a battery reading into the history store at most once per
        /// five minutes, keeping the file small while still capturing trends.
        /// Honors the user's HistoryEnabled setting.
        /// </summary>
        private void RecordHistory(int percent, bool isOnAcPower)
        {
            if (!_settings.HistoryEnabled) return;

            var now = DateTime.UtcNow;
            if ((now - _lastHistoryWriteUtc).TotalMinutes < 5) return;
            _lastHistoryWriteUtc = now;

            var entry = new BatteryHistoryEntry(now, percent, isOnAcPower);

            // Written off the UI thread. Append serialises the whole list and
            // rewrites the file, and this is called from the 30-second UI tick:
            // as the history grew towards its 5000-entry cap that write became
            // visible jank every five minutes, on the window and on the tray
            // menu alike.
            //
            // Chained rather than run in parallel, so the entries still reach the
            // file in the order they were recorded and two writes never race for
            // one file. Each link swallows its own failure: a history write must
            // not take the monitoring down with it.
            lock (_historyWriteLock)
            {
                _historyWriteChain = _historyWriteChain.ContinueWith(
                    _ =>
                    {
                        try
                        {
                            _historyStore.Append(entry);
                        }
                        catch (Exception ex)
                        {
                            DiagnosticLog.WriteException("RecordHistory", ex);
                        }
                    },
                    CancellationToken.None,
                    TaskContinuationOptions.None,
                    TaskScheduler.Default);
            }
        }

        private void PlayAudibleAlert(string message)
        {
            if (IsAudibleSuppressed())
            {
                DiagnosticLog.Write("PlayAudibleAlert: suppressed by quiet hours / Focus Assist");
                return;
            }

            try { SystemSounds.Beep.Play(); }
            catch (Exception ex) { DiagnosticLog.WriteException("PlayAudibleAlert.Beep", ex); }

            try { _speechSynthesizer.SpeakAsync(message); }
            catch (Exception ex) { DiagnosticLog.WriteException("PlayAudibleAlert.Speak", ex); }
        }

        /// <summary>
        /// True when audible alerting should be silenced. Delegates to the pure,
        /// unit-tested <see cref="QuietHoursEvaluator"/>. When the user has opted
        /// out of Focus Assist awareness, only the manual quiet-hours window applies.
        /// </summary>
        private bool IsAudibleSuppressed()
        {
            try
            {
                if (!_settings.RespectFocusAssist)
                    return _quietHoursEvaluator.IsWithinQuietHours();

                return _quietHoursEvaluator.IsAudibleAlertSuppressed();
            }
            catch (Exception ex)
            {
                DiagnosticLog.WriteException("IsAudibleSuppressed", ex);
                return false;
            }
        }

        private void StartAlarmTimerIfNeeded(bool forceRestart = false)
        {
            var desiredInterval = TimeSpan.FromSeconds(_settings.AlertRepeatIntervalSeconds);

            // If the timer is already running and we're not forcing a restart,
            // do NOTHING. Setting .Interval on a running DispatcherTimer resets
            // its countdown, which prevents long intervals from ever firing.
            if (_alarmTimer.IsEnabled && !forceRestart)
            {
                return;
            }

            _alarmTimer.Stop();
            _alarmTimer.Interval = desiredInterval;
            _alarmTimer.Start();
        }

        /// <summary>
        /// Runs the smart-plug decision for one battery reading.
        /// </summary>
        /// <remarks>
        /// Snooze is deliberately not consulted here. A snooze means "stop
        /// telling me", not "stop protecting me": the reminders go quiet and the
        /// plug carries on switching the charger. Adding an IsSnoozed() check
        /// would quietly turn snooze into a way to disable the protection.
        /// </remarks>
        private async Task EvaluateSmartPlugAsync(BatteryBand band)
 {
  try
  {
   if (!_settings.SmartPlugEnabled) return;
   var controller = EnsureSmartPlugController();
   if (controller == null) return;

   SmartPlugStatus status = await controller.EvaluateAsync(band);

   // A switch that was needed and did not happen is reported once, whatever the
   // snooze says: a snooze silences reminders, it does not mean "let the charger
   // do whatever it likes".
   bool switchWasNeeded = band == BatteryBand.High || band == BatteryBand.Low;

   if (status.LastError != SmartPlugError.None && switchWasNeeded && !_plugFailureNotified)
   {
    _plugFailureNotified = true;
    ShowToastNotification("Battery Guardian",
     $"The smart plug did not answer, so the charger was not switched. {status.Message}");
   }
   else if (status.LastError == SmartPlugError.None)
   {
    _plugFailureNotified = false;
   }

   // Log when the plug's answer changes, not every reading: a failure or a
   // switch is what someone needs to see afterwards.
   string line = $"PLUG: {status.LastError} | {status.Message} | relay={status.Relay} " +
                 $"intent={controller.IntendedRelay} band={band}";
   if (status.LastError != SmartPlugError.None || line != _lastPlugLine)
   {
    DiagnosticLog.WriteAlways(line);
    _lastPlugLine = line;
   }
  }
  catch (Exception ex) { DiagnosticLog.WriteException("EvaluateSmartPlugAsync", ex); }
 }

 // ------- Sleep, shutdown and return -------

 private void SystemEvents_PowerModeChanged(object sender, PowerModeChangedEventArgs e)
 {
  DiagnosticLog.WriteAlways($"SLEEP: PowerModeChanged {e.Mode}");
  if (e.Mode == PowerModes.Suspend) HandleGoingAway("suspend");
  else if (e.Mode == PowerModes.Resume)
  {
   // The connection certainly died while the machine was asleep, and the
   // adapter has no way to know if the OS never told it. Start clean.
   // Detached under the lock and disposed on the pool: this handler runs on a
   // SystemEvents thread, but the same field is being replaced from the tick.
   _ = DisposeSmartPlugControllerAsync("resume");

   // Decide from the current charge and the current relay state, immediately -
   // waiting for the next tick would leave the plug cut for up to 30 seconds
   // after the user is already back at the keyboard.
   //
   // On the dispatcher, not here: this handler runs on a SystemEvents thread, and
   // RefreshBatteryStatus touches controls. Calling it directly threw
   // InvalidOperationException on every wake, and the blanket handler swallowed it.
   Dispatcher.BeginInvoke(new Action(() => RefreshBatteryStatus()));
  }
 }

 private void SystemEvents_SessionEnding(object sender, SessionEndingEventArgs e)
 {
  DiagnosticLog.WriteAlways("SLEEP: SessionEnding");

  // The same path Exit takes. Waiting here is deliberate and is not a UI
  // freeze: this runs on a SystemEvents thread, and Windows waits for the
  // handler to return before it kills the process - the only window the cut
  // has to complete in. Bounded, because a shutdown waits for nobody forever.
  try
  {
   if (!ShutdownAsync("session end").Wait(TimeSpan.FromSeconds(4)))
   {
    DiagnosticLog.WriteAlways("SHUTDOWN (session end): did not finish in time.");
   }
  }
  catch (Exception ex) { DiagnosticLog.WriteException("SessionEnding", ex); }

  // Closed is never raised on a session end, so the rest of the cleanup has to
  // happen here or not at all.
  RunClosedCleanup();
 }

 /// <summary>
 /// Records the relay state and cuts the plug. A shutdown gives the app a few
 /// seconds at most, so this is one attempt with a short timeout rather than the
 /// controller's retrying evaluation.
 /// </summary>
 /// <remarks>
 /// The state is recorded even when the command fails: on the way back the app
 /// still knows what the plug was meant to be, and the user is told if the
 /// switch did not happen.
 /// </remarks>
 /// <summary>
 /// Runs the sleep path on demand so it can be checked without closing the lid:
 /// cut the plug, wait, put it back, and report what happened.
 /// </summary>
 /// <summary>
 /// Asks the plug what it is doing, right now, and puts the answer on screen so
 /// it can be compared with the physical socket. Nothing is switched.
 /// </summary>
 private async Task ShowPlugStatusAsync()
 {
  try
  {
   SmartPlugController? controller = EnsureSmartPlugController();
   if (controller == null)
   {
    System.Windows.MessageBox.Show(
     "The smart plug is not configured.\n\nTurn it on in Settings and enter the device ID, IP address and local key.",
     "Smart Plug", MessageBoxButton.OK, MessageBoxImage.Information);
    return;
   }

   SmartPlugStatus status = await controller.ReadStatusAsync(TimeSpan.FromSeconds(5));
   DiagnosticLog.WriteAlways($"PLUG READ: relay={status.Relay} error={status.LastError} message='{status.Message}'");

   string text =
    $"Relay state: {status.Relay}\n" +
    $"Answer: {(status.Connected ? "yes" : "no")}\n" +
    $"Last error: {status.LastError}\n" +
    $"Message: {status.Message}\n\n" +
    $"Does that match the socket? A plug that is switched off should say Off.";

   System.Windows.MessageBox.Show(text, "Smart Plug",
    MessageBoxButton.OK,
    status.Connected ? MessageBoxImage.Information : MessageBoxImage.Warning);
  }
  catch (Exception ex)
  {
   DiagnosticLog.WriteAlways($"PLUG READ failed: {ex.GetType().Name}: {ex.Message}");
   System.Windows.MessageBox.Show("Could not read the plug: " + ex.Message,
    "Smart Plug", MessageBoxButton.OK, MessageBoxImage.Warning);
  }
 }

 private async Task TestSleepHandlingAsync()
 {
  try
  {
   DiagnosticLog.WriteAlways("SLEEP TEST: starting.");
   HandleGoingAway("test");
   await Task.Delay(TimeSpan.FromSeconds(3));

   // What happens after a real wake: evaluate from the live state.
   RefreshBatteryStatus();
   await Task.Delay(TimeSpan.FromSeconds(1));

   ShowToastNotification("Battery Guardian",
    $"Sleep handling tested. Log: {DiagnosticLog.GetLogPath()}");
   DiagnosticLog.WriteAlways("SLEEP TEST: finished.");
  }
  catch (Exception ex)
  {
   DiagnosticLog.WriteAlways($"SLEEP TEST: failed - {ex.GetType().Name}: {ex.Message}");
  }
 }

 private void HandleGoingAway(string reason)
 {
  // Nothing in here may wait. Holding the UI thread while a socket opens is what
  // keeps the machine awake on the way to sleep, and an app that fights suspend
  // is an app people uninstall. The switch still goes down - the command is
  // handed to the thread pool and the handler returns at once.
  try
  {
   // Read under the lock that guards disposal. A bare read here could take a
   // reference to a controller another thread had already detached and was
   // closing, and the cut then went out on a socket being torn down.
   SmartPlugController? controller = CurrentSmartPlugController();

   DiagnosticLog.WriteAlways(
    $"SLEEP: going away ({reason}). plugEnabled={_settings.SmartPlugEnabled} " +
    $"switchOffOnSleep={_settings.SmartPlugOffWhenSleeping} " +
    $"controller={(controller == null ? "none" : "present")} " +
    $"lastSeen={(controller == null ? "?" : controller.Status.Relay.ToString())} " +
    $"intent={(controller == null ? "?" : controller.IntendedRelay.ToString())}");

   if (!SmartPlugSleepPolicy.ShouldSwitchOff(_settings.SmartPlugEnabled, _settings.SmartPlugOffWhenSleeping))
   {
    DiagnosticLog.WriteAlways("SLEEP: not cutting - feature or plug control is off.");
    return;
   }

   if (controller == null)
   {
    DiagnosticLog.WriteAlways("SLEEP: not cutting - no controller (plug not configured).");
    return;
   }

   // No state is recorded. The cut is the whole job: on the way back the rules
   // read the live charge and the live relay and decide for themselves, which is
   // the only answer that can account for a battery that changed while the
   // machine was asleep.
   DiagnosticLog.WriteAlways($"SLEEP: cutting the plug ({reason}).");

   // Fire and forget. If the machine suspends before this completes, the plug
   // stays on - accepted, and logged on the way back in.
   // The timeout is three seconds rather than two: the cut now confirms itself
   // with one read inside the same budget, and a confirmation that never gets
   // its round trip is reported as a cut that could not be confirmed.
   _ = Task.Run(async () =>
   {
    try
    {
     await CutAndVerifyAsync(controller, $"SLEEP ({reason})", TimeSpan.FromSeconds(3));
    }
    catch (Exception ex)
    {
     DiagnosticLog.WriteAlways($"SLEEP: cut failed - {ex.GetType().Name}: {ex.Message}");
    }
   });
  }
  catch (Exception ex) { DiagnosticLog.WriteException("HandleGoingAway", ex); }
 }

 /// <summary>
 /// Sends the cut and then asks the plug what it actually did.
 /// </summary>
 /// <param name="controller">The controller to cut through.</param>
 /// <param name="context">Prefix for the log lines, e.g. <c>SLEEP (suspend)</c>.</param>
 /// <param name="timeout">Hard limit for the send and for the confirming read.</param>
 /// <remarks>
 /// The cut used to go out with verification off, so the app called it done as
 /// soon as the packet left. A plug that had gone half-open on the way to sleep
 /// dropped the command and stayed switched on, and nothing anywhere said so:
 /// the charger ran all night and the log looked like a clean cut. The read
 /// costs one round trip inside the same timeout, and a cut that cannot be
 /// confirmed is now logged and put in front of the user.
 /// </remarks>
 private async Task CutAndVerifyAsync(SmartPlugController controller, string context, TimeSpan timeout)
 {
  SmartPlugStatus status = await controller.SetRelayAsync(
   on: false,
   timeout: timeout,
   verify: true,
   waitForGate: false,
   retryBackoffMs: Array.Empty<int>()).ConfigureAwait(false);

  DiagnosticLog.WriteAlways(
   $"{context}: cut finished, error={status.LastError} relay={status.Relay} message='{status.Message}'.");

  if (status.LastError == SmartPlugError.None && status.Relay == RelayState.Off) return;

  // Not confirmed: the send failed, or the confirming read came back as
  // anything but Off. Both mean the charger may still be live, so say it.
  DiagnosticLog.WriteAlways(
   $"{context}: the plug did not confirm the cut - relay={status.Relay}, error={status.LastError}.");

  ShowToastNotification("Battery Guardian",
   "The smart plug did not confirm that the charger was switched off - check the socket. " +
   $"{status.Message}");
 }

 private SmartPlugController? EnsureSmartPlugController()
 {
 if (!_settings.SmartPlugEnabled)
 {
  // Through the one lock-guarded dispose path. Disposing here directly raced
  // the resume handler and the settings window, which could be detaching the
  // same instance at that moment.
  _ = DisposeSmartPlugControllerAsync("plug control is off");
  return null;
 }
 var localKey = _smartPlugCredStore.Load();
 if (localKey == null)
 {
  DiagnosticLog.WriteAlways("PLUG: no local key stored - nothing can be sent. Re-enter it in Settings.");
  return null;
 }
 // The levels are not part of the plug's configuration any more: the band
 // arrives already classified, from the same pair the alerts use.
 var config = new SmartPlugConfig(true, _settings.HighBatteryThreshold, _settings.LowBatteryThreshold, _settings.SmartPlugDeviceId, _settings.SmartPlugHost, _settings.SmartPlugPort, _settings.SmartPlugRelayDp, 3);
 string? configError = config.ValidationError();
 if (configError != null)
 {
  DiagnosticLog.WriteAlways($"PLUG: configuration rejected - {configError}");
  return null;
 }

 // Created under the lock. Two callers - the refresh tick and the tray item -
 // could reach here together and each build a controller; the second then
 // overwrote the first without disposing it, which left an open socket behind
 // for the life of the process.
 lock (_smartPlugLock)
 {
  if (_smartPlugController == null)
  {
   byte[] keyBytes;
   try
   {
    keyBytes = TuyaLocalKey.Parse(localKey);
   }
   catch (ArgumentException ex)
   {
    // A stored key that cannot be parsed used to throw into a catch that only
    // wrote when logging was on, so the plug simply never worked.
    DiagnosticLog.WriteAlways($"PLUG: stored local key is unusable - {ex.Message}");
    return null;
   }
   var plug = new TuyaSmartPlug(
    _settings.SmartPlugDeviceId,
    _settings.SmartPlugHost,
    _settings.SmartPlugPort,
    keyBytes,
    _settings.SmartPlugRelayDp,
    protocolVersion: _settings.SmartPlugProtocolVersion);
   _smartPlugController = new SmartPlugController(plug, config);
  }
  return _smartPlugController;
 }
 }

 /// <summary>
 /// The one place the controller is detached from the field. Returns what it
 /// removed, so two callers racing to dispose it cannot both dispose the same
 /// instance - the second one gets null.
 /// </summary>
 private SmartPlugController? DetachSmartPlugController()
 {
  lock (_smartPlugLock)
  {
   SmartPlugController? controller = _smartPlugController;
   _smartPlugController = null;
   return controller;
  }
 }

 /// <summary>
 /// The current controller, read under the lock that guards creation and
 /// disposal, so a caller never picks up a reference that is being torn down.
 /// </summary>
 private SmartPlugController? CurrentSmartPlugController()
 {
  lock (_smartPlugLock)
  {
   return _smartPlugController;
  }
 }

 /// <summary>
 /// Detaches the plug controller and disposes it on the thread pool.
 /// </summary>
 /// <remarks>
 /// Disposal closes the socket, and TuyaSmartPlug.Dispose waits for that
 /// teardown to finish. Called inline from a UI handler it blocked the window
 /// for as long as the plug took to answer, so the work is handed to the pool
 /// and the caller awaits the returned task.
 /// </remarks>
 private Task DisposeSmartPlugControllerAsync(string reason)
 {
  SmartPlugController? controller = DetachSmartPlugController();
  if (controller == null) return Task.CompletedTask;

  DiagnosticLog.WriteAlways($"PLUG: disposing the controller ({reason}).");

  return Task.Run(() =>
  {
   try
   {
    controller.Dispose();
   }
   catch (Exception ex)
   {
    DiagnosticLog.WriteException($"DisposeSmartPlugController ({reason})", ex);
   }
  });
 }

 private void ShowToastNotification(string title, string message)
        {
            _toastService.Show(title, message);
        }
    }
}
