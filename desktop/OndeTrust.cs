using System;
using System.Collections.Generic;
using System.IO;
using System.Security.Cryptography;
using System.Text;

namespace Pluxy {
    internal sealed class OndeTrust {
        private readonly object gate=new object();
        private readonly string path=Path.Combine(Native.Data,"onde-phones.json");
        private readonly HashSet<string> allowed=new HashSet<string>();
        private readonly Dictionary<string,long> used=new Dictionary<string,long>();

        internal OndeTrust() {
            try {
                if(File.Exists(path)) foreach(var value in Native.Json.Deserialize<string[]>(File.ReadAllText(path)))
                    allowed.Add(value);
            } catch(Exception error) { Native.Log(error); }
        }

        internal string ReadIdentity(string[] fields) {
            if(fields.Length!=9 || fields[7].Length>48) return null;
            long time,now=DateTimeOffset.UtcNow.ToUnixTimeSeconds();
            if(!long.TryParse(fields[4],out time) || time<now-60 || time>now+60) return null;
            string fingerprint;
            try {
                var modulus=Convert.FromBase64String(fields[5]);
                var exponent=Convert.FromBase64String(fields[6]);
                var signature=Convert.FromBase64String(fields[8]);
                if(modulus.Length!=256 || exponent.Length!=3 || exponent[0]!=1 ||
                    exponent[1]!=0 || exponent[2]!=1 || signature.Length!=256) return null;
                using(var rsa=new RSACryptoServiceProvider()) {
                    rsa.PersistKeyInCsp=false;
                    rsa.ImportParameters(new RSAParameters { Modulus=modulus,Exponent=exponent });
                    var message=Encoding.UTF8.GetBytes(string.Join("\t",fields,0,8));
                    if(!rsa.VerifyData(message,CryptoConfig.MapNameToOID("SHA256"),signature)) return null;
                }
                using(var sha=SHA256.Create()) fingerprint=Convert.ToBase64String(sha.ComputeHash(modulus));
            } catch(FormatException) { return null; }
            catch(CryptographicException) { return null; }
            lock(gate) {
                foreach(var key in new List<string>(used.Keys)) if(used[key]<now) used.Remove(key);
                var request=fingerprint+":"+fields[1];
                if(used.ContainsKey(request) || used.Count>=512) return null;
                used.Add(request,time+60);
            }
            return fingerprint;
        }

        internal bool IsAllowed(string identity) {
            lock(gate) return identity!=null && allowed.Contains(identity);
        }

        internal void Remember(string identity) {
            if(identity==null) return;
            lock(gate) {
                if(!allowed.Add(identity)) return;
                Save();
            }
        }

        internal void Clear() {
            lock(gate) { allowed.Clear(); Save(); }
        }

        private void Save() {
            try {
                Directory.CreateDirectory(Native.Data);
                Native.WriteAtomic(path,Native.Json.Serialize(new List<string>(allowed)));
            } catch(Exception error) { Native.Log(error); }
        }
    }
}
