using System;
using System.Drawing;
using System.Windows.Forms;

namespace Pluxy {
    internal sealed class BluRayWindow : Form {
        private readonly MpvSession player=new MpvSession();
        private readonly Panel screen=new Panel { Dock=DockStyle.Fill, BackColor=Color.Black };
        private readonly Label status=new Label { AutoSize=true, ForeColor=Color.Gainsboro, Padding=new Padding(8) };
        private bool ready;
        private bool sending;

        public BluRayWindow(string title,string path,string audio) {
            Text=title+" · Blu-ray · Pluxy";
            ClientSize=new Size(1100,660);
            MinimumSize=new Size(540,340);
            StartPosition=FormStartPosition.CenterParent;
            BackColor=Color.FromArgb(22,24,29);
            Font=new Font("Segoe UI",10);
            var bar=new FlowLayoutPanel { Dock=DockStyle.Bottom, AutoSize=true, Padding=new Padding(8), WrapContents=true };
            bar.Controls.Add(Button("Menu principal","menu"));
            bar.Controls.Add(Button("Menu contextuel","popup"));
            bar.Controls.Add(Button("Retour au disque","prev"));
            status.Text="Ouverture du Blu-ray…";
            bar.Controls.Add(status);
            Controls.Add(screen);
            Controls.Add(bar);
            Shown+=async (sender,args)=> {
                Native.DarkFrame(this);
                try {
                    await player.Start("bd://",screen.Handle,audio,0,discPath:path);
                    if(IsDisposed) return;
                    ready=true;
                    status.Text="Flèches et Entrée · Échap pour fermer";
                } catch(Exception error) {
                    if(IsDisposed) return;
                    Native.Log(error);
                    status.Text="Impossible d’ouvrir le disque.";
                    player.Dispose();
                }
            };
            FormClosed+=(sender,args)=>player.Dispose();
        }

        private Button Button(string label,string action) {
            var button=new Button { Text=label, AutoSize=true, FlatStyle=FlatStyle.Flat, ForeColor=Color.WhiteSmoke };
            button.Click+=(sender,args)=>Navigate(action);
            return button;
        }

        protected override bool ProcessCmdKey(ref Message message,Keys keyData) {
            string action;
            switch(keyData) {
                case Keys.Up: action="up"; break;
                case Keys.Down: action="down"; break;
                case Keys.Left: action="left"; break;
                case Keys.Right: action="right"; break;
                case Keys.Enter: action="select"; break;
                case Keys.Back: action="prev"; break;
                case Keys.Escape: Close(); return true;
                default: return base.ProcessCmdKey(ref message,keyData);
            }
            Navigate(action);
            return true;
        }

        private async void Navigate(string action) {
            if(!ready || sending || IsDisposed) return;
            sending=true;
            try { await player.Command("discnav",action); }
            catch(Exception error) {
                if(!IsDisposed) { Native.Log(error); status.Text="Commande de navigation indisponible."; }
            } finally { sending=false; }
        }
    }
}
