using System;
using System.Drawing;
using System.IO;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace Pluxy {
    internal static class OndeWindow {
        private static readonly Color Ground=Color.FromArgb(15,28,25);
        private static readonly Color Paper=Color.FromArgb(224,237,216);
        private static readonly Color Mint=Color.FromArgb(182,242,207);

        internal static bool Ask(string sender,string address,bool canRemember,out bool remember) {
            using(var form=new Form {
                Text="Pluxy Onde",AutoScaleMode=AutoScaleMode.Dpi,StartPosition=FormStartPosition.CenterScreen,
                ClientSize=new Size(416,237),FormBorderStyle=FormBorderStyle.FixedDialog,MaximizeBox=false,MinimizeBox=false,
                BackColor=Ground,ForeColor=Paper,TopMost=true,Font=new Font("Segoe UI",10f)
            }) {
                var heading=new Label {Text="Écouter le direct",Font=new Font("Segoe UI",21f,FontStyle.Bold),AutoSize=true,Location=new Point(24,24)};
                var device=new Label {Text=sender+" · "+address,AutoEllipsis=true,Size=new Size(366,34),Location=new Point(25,71)};
                var consent=new CheckBox {Text="Autoriser ce téléphone pour les prochains directs",AutoSize=true,
                    Location=new Point(25,122),Visible=canRemember};
                var yes=new Button {Text="Écouter",DialogResult=DialogResult.OK,FlatStyle=FlatStyle.Flat,
                    BackColor=Mint,ForeColor=Ground,Size=new Size(108,43),Location=new Point(282,170)};
                yes.FlatAppearance.BorderSize=0;
                var no=new Button {Text="Refuser",DialogResult=DialogResult.Cancel,FlatStyle=FlatStyle.Flat,
                    ForeColor=Paper,Size=new Size(108,43),Location=new Point(163,170)};
                form.Controls.AddRange(new Control[]{heading,device,consent,no,yes});
                form.AcceptButton=no;
                form.CancelButton=no;
                form.Shown+=(s,e)=>no.Focus();
                bool accepted=form.ShowDialog()==DialogResult.OK;
                remember=accepted && consent.Checked;
                return accepted;
            }
        }

        internal static Form Open(Uri stream,string pcId) {
            var form=new Form {Text="Pluxy Onde",StartPosition=FormStartPosition.CenterScreen,BackColor=Ground,
                ClientSize=new Size(620,560),MinimumSize=new Size(430,470),AutoScaleMode=AutoScaleMode.Dpi};
            var status=new Label {Text="Connexion au direct…",Dock=DockStyle.Fill,TextAlign=ContentAlignment.MiddleCenter,ForeColor=Paper};
            var browser=new WebView2 {Dock=DockStyle.Fill,DefaultBackgroundColor=Ground,Visible=false,
                CreationProperties=new CoreWebView2CreationProperties {
                    UserDataFolder=Path.Combine(Native.Data,"OndeWebView"),
                    AdditionalBrowserArguments="--autoplay-policy=no-user-gesture-required"
                }};
            form.Controls.Add(status);
            form.Controls.Add(browser);
            form.Shown+=async (sender,args)=> {
                try {
                    await browser.EnsureCoreWebView2Async();
                    if(form.IsDisposed) return;
                    var core=browser.CoreWebView2;
                    core.Settings.AreHostObjectsAllowed=false;
                    core.Settings.IsWebMessageEnabled=false;
                    core.Settings.AreDevToolsEnabled=false;
                    core.Settings.AreDefaultContextMenusEnabled=false;
                    core.NavigationStarting+=(s,e)=>e.Cancel=!IsStreamUri(stream,e.Uri);
                    core.NewWindowRequested+=(s,e)=>e.Handled=true;
                    core.DownloadStarting+=(s,e)=>e.Cancel=true;
                    core.PermissionRequested+=(s,e)=>e.State=CoreWebView2PermissionState.Deny;
                    core.AddWebResourceRequestedFilter("*",CoreWebView2WebResourceContext.All);
                    core.WebResourceRequested+=(s,e)=> {
                        if(!IsStreamUri(stream,e.Request.Uri))
                            e.Response=core.Environment.CreateWebResourceResponse(null,403,"Forbidden","");
                    };
                    browser.Visible=true;
                    browser.BringToFront();
                    core.Navigate(new UriBuilder(stream) {Fragment="pc="+pcId+"&auto=1"}.Uri.AbsoluteUri);
                } catch(Exception error) {
                    if(form.IsDisposed) return;
                    Native.Log(error);
                    status.Text="Le lecteur intégré est indisponible.";
                    var open=new Button {Text="Ouvrir dans le navigateur",Dock=DockStyle.Bottom,Height=48};
                    open.Click+=(s,e)=>System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(
                        new UriBuilder(stream) {Fragment="pc="+pcId}.Uri.AbsoluteUri) {UseShellExecute=true});
                    form.Controls.Add(open);
                    open.BringToFront();
                }
            };
            form.Show();
            return form;
        }

        private static bool IsStreamUri(Uri root,string value) {
            Uri uri;
            return Uri.TryCreate(value,UriKind.Absolute,out uri) && uri.Scheme==root.Scheme &&
                uri.Host==root.Host && uri.Port==root.Port && uri.UserInfo.Length==0 &&
                uri.AbsolutePath.StartsWith(root.AbsolutePath,StringComparison.Ordinal);
        }
    }
}
