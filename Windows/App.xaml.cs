using System;
using System.IO;
using System.Windows;
using System.Windows.Threading;
using Microsoft.Toolkit.Uwp.Notifications;

namespace BatteryGuardian
{
    public partial class App : System.Windows.Application
    {
        protected override void OnStartup(StartupEventArgs e)
        {
            // Log every unhandled exception, but do not claim to have handled
            // the ones that mean the app no longer knows what it is doing.
            //
            // This handler used to log and set Handled = true for everything.
            // That told WPF the exception had been dealt with, so the app carried
            // on in an unknown state - which is how a cross-thread
            // InvalidOperationException raised on every resume went unnoticed: it
            // was logged as noise, the window was left half updated, and nothing
            // ever stopped.
            AppDomain.CurrentDomain.UnhandledException += (s, args) => LogCrash("AppDomain", args.ExceptionObject as Exception);
            DispatcherUnhandledException += (s, args) =>
            {
                LogCrash("Dispatcher", args.Exception);
                args.Handled = IsRecoverable(args.Exception);
            };

            try
            {
                base.OnStartup(e);

                ToastNotificationManagerCompat.OnActivated += toastArgs =>
                {
                    Current.Dispatcher.Invoke(() =>
                    {
                        if (Current.MainWindow is MainWindow mainWindow)
                        {
                            mainWindow.Show();
                            mainWindow.WindowState = WindowState.Normal;
                            mainWindow.Activate();
                        }
                    });
                };
            }
            catch (Exception ex)
            {
                LogCrash("OnStartup", ex);
                throw;
            }
        }

        /// <summary>
        /// True only for an exception that came from one failed operation and
        /// left the app's state intact.
        /// </summary>
        /// <remarks>
        /// Disk, socket and timeout failures are ordinary here: this app writes
        /// a log and a history file and talks to a plug over the LAN, and the
        /// code that raises them already reports them. Everything else - a null
        /// reference, a failed cast, a cross-thread access, a broken invariant -
        /// means the app has lost track of its own state. Those are left
        /// unhandled on purpose, so the app stops instead of carrying on with a
        /// lie and failing somewhere less obvious later.
        /// </remarks>
        private static bool IsRecoverable(Exception? ex)
        {
            switch (ex)
            {
                case null:
                    return false;
                case IOException:
                case UnauthorizedAccessException:
                case TimeoutException:
                case OperationCanceledException:
                case System.Net.Sockets.SocketException:
                    return true;
                case AggregateException aggregate:
                    // Recoverable only if there is something in it and every
                    // member is recoverable.
                    if (aggregate.InnerExceptions.Count == 0) return false;
                    foreach (Exception inner in aggregate.InnerExceptions)
                    {
                        if (!IsRecoverable(inner)) return false;
                    }
                    return true;
                default:
                    return false;
            }
        }

        private static void LogCrash(string source, Exception? ex)
        {
            try
            {
                string logPath = Path.Combine(
                    Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                    "BatteryGuardian",
                    "crash.log");

                Directory.CreateDirectory(Path.GetDirectoryName(logPath)!);

                File.AppendAllText(logPath,
                    $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] [{source}]{Environment.NewLine}" +
                    $"{ex?.ToString() ?? "(null exception)"}{Environment.NewLine}" +
                    new string('-', 80) + Environment.NewLine);
            }
            catch { /* nothing we can do */ }
        }
    }
}