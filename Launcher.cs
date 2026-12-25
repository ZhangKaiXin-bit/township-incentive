using System;
using System.IO;
using System.Diagnostics;
using System.Windows.Forms;
using System.Drawing;
using System.Text;

class Launcher : Form {
    Process server;
    string url;
    Label state = new Label { Left=24, Top=20, Width=475, Height=40, Text="正在启动本地服务，请稍候…" };
    Button home = new Button { Text="打开系统",Left=24,Top=70,Width=210,Height=44,Enabled=false };
    Button stop = new Button { Text="停止并退出",Left=266,Top=70,Width=210,Height=44 };
    [STAThread] static void Main(){Application.EnableVisualStyles(); Application.Run(new Launcher());}
    Launcher(){
        if(Array.IndexOf(Environment.GetCommandLineArgs(),"--self-test")>=0) Environment.ExitCode=1;
        Text="乡镇负责人计提测算系统"; ClientSize=new Size(500,150); Font=new Font("Microsoft YaHei UI",10); StartPosition=FormStartPosition.CenterScreen;
        FormBorderStyle=FormBorderStyle.FixedSingle; MaximizeBox=false;
        Controls.AddRange(new Control[]{state,home,stop});
        home.Click+=(s,e)=>Open();stop.Click+=(s,e)=>Close();
        Shown+=(s,e)=>Start(); FormClosing+=(s,e)=>{if(server!=null)try{if(!server.HasExited){server.StandardInput.Close();if(!server.WaitForExit(8000))server.Kill();}}catch(InvalidOperationException){}};
    }
    void Open(){try{Process.Start(url);}catch{MessageBox.Show("请在浏览器打开："+url);}}
    void Start(){
        try{
            string dir=AppDomain.CurrentDomain.BaseDirectory;
            var info=new ProcessStartInfo(Path.Combine(dir,@"runtime\bin\java.exe"),"-Dfile.encoding=UTF-8 -Dbonus.launcher=true -jar township-incentive.jar --server.port=0");
            info.RedirectStandardInput=true;
            info.WorkingDirectory=dir;info.CreateNoWindow=true;info.UseShellExecute=false;info.RedirectStandardOutput=true;info.RedirectStandardError=true;
            server=new Process{StartInfo=info,EnableRaisingEvents=true};
            server.OutputDataReceived+=(s,e)=>{if(e.Data!=null && e.Data.StartsWith("READY http://127.0.0.1:") && !IsDisposed) BeginInvoke(new Action(()=>{
                url=e.Data.Substring(6);state.Text="运行中 · "+url+"　请保留此窗口";
                home.Enabled=true;
                if(Array.IndexOf(Environment.GetCommandLineArgs(),"--self-test")>=0){Environment.ExitCode=0; Close(); return;}
                Open();
            }));};
            server.Exited+=(s,e)=>{if(!IsDisposed && IsHandleCreated)BeginInvoke(new Action(()=>{state.Text="服务已停止。请检查是否已启动，或运行 debug.cmd 查看原因。";home.Enabled=false;}));};
            server.Start();server.BeginOutputReadLine();server.BeginErrorReadLine();
        }catch(Exception ex){state.Text="启动失败，请完整解压运行包："+ex.Message;}
    }
}
