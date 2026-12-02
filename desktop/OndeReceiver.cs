using System;
using System.Diagnostics;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace Pluxy {
    internal sealed class OndeReceiver : IDisposable {
        internal const int Port = 47832;
        private readonly Form window;
        private readonly UdpClient socket;
        private readonly string id = Native.InstanceName.Substring(Native.InstanceName.Length - 16).ToLowerInvariant();
        private readonly string token = Guid.NewGuid().ToString("N");
        private int pending;
        private volatile bool closed;

        private OndeReceiver(Form window) {
            this.window = window;
            socket = LibraryClient.DiscoverySocket(Port);
            Listen();
        }

        internal static OndeReceiver Start(Form window) {
            try { return new OndeReceiver(window); }
            catch(SocketException error) { Native.Log(error); return null; }
        }

        private async void Listen() {
            while(!closed) {
                try { Handle(await socket.ReceiveAsync().ConfigureAwait(false)); }
                catch(ObjectDisposedException) { return; }
                catch(SocketException error) { if(!closed) Native.Log(error); return; }
                catch(Exception error) { if(!closed) Native.Log(error); }
            }
        }

        private void Handle(UdpReceiveResult packet) {
            if(packet.Buffer.Length > 1200) return;
            var sender = packet.RemoteEndPoint;
            var fields = Encoding.UTF8.GetString(packet.Buffer).Split('\t');
            if(fields.Length < 2 || !Regex.IsMatch(fields[1], "^[a-f0-9]{32}$")) return;
            if((fields[0] != "ONDE_DISCOVER_1" && fields[0] != "ONDE_OFFER_1") || !IsLanPeer(sender.Address)) return;
            var request = fields[1];
            if(fields[0] == "ONDE_DISCOVER_1" && fields.Length == 2) {
                Reply(sender, "ONDE_PC_1", request, id, token, Environment.MachineName);
                return;
            }

            Uri url;
            if(fields[0] != "ONDE_OFFER_1" || fields.Length != 4 || fields[2] != token ||
                !TryStreamUrl(fields[3], sender.Address, out url)) return;
            if(Interlocked.CompareExchange(ref pending, 1, 0) != 0) {
                Reply(sender, "ONDE_ACK_1", request, "busy");
                return;
            }
            try {
                window.BeginInvoke((Action)(() => {
                    try {
                        if(closed) return;
                        var decision = MessageBox.Show("Écouter le direct du téléphone (" + sender.Address + ") ?",
                            "Pluxy Onde", MessageBoxButtons.YesNo, MessageBoxIcon.Question,
                            MessageBoxDefaultButton.Button2, MessageBoxOptions.DefaultDesktopOnly);
                        if(decision == DialogResult.Yes)
                            Process.Start(new ProcessStartInfo(url.AbsoluteUri) { UseShellExecute = true });
                    } catch(Exception error) {
                        Native.Log(error);
                        MessageBox.Show("Impossible d’ouvrir le lecteur Onde.", "Pluxy Onde");
                    } finally { Interlocked.Exchange(ref pending, 0); }
                }));
                Reply(sender, "ONDE_ACK_1", request, "pending");
            } catch(InvalidOperationException) { Interlocked.Exchange(ref pending, 0); }
        }

        internal static bool TryStreamUrl(string value, IPAddress sender, out Uri url) {
            return Uri.TryCreate(value, UriKind.Absolute, out url) && url.Scheme == "http" &&
                url.Host == sender.ToString() && url.Port >= 1024 && url.UserInfo.Length == 0 &&
                url.Query.Length == 0 && url.Fragment.Length == 0 &&
                Regex.IsMatch(url.AbsolutePath, "^/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}/$");
        }

        private static bool IsLanPeer(IPAddress sender) {
            return NetworkInterface.GetAllNetworkInterfaces().Any(adapter =>
                adapter.OperationalStatus == OperationalStatus.Up &&
                (adapter.NetworkInterfaceType == NetworkInterfaceType.Ethernet ||
                 adapter.NetworkInterfaceType == NetworkInterfaceType.Wireless80211) &&
                adapter.GetIPProperties().UnicastAddresses.Any(local => local.IPv4Mask != null &&
                    LanDiscoveryTargets.SameSubnet(local.Address, local.IPv4Mask, sender)));
        }

        private void Reply(IPEndPoint sender, params string[] fields) {
            var bytes = Encoding.UTF8.GetBytes(string.Join("\t", fields));
            socket.Send(bytes, bytes.Length, sender);
        }

        public void Dispose() {
            closed = true;
            socket.Close();
        }
    }
}
