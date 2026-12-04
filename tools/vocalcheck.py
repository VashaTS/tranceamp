import sys, torch, numpy as np, soundfile as sf
torch.set_num_threads(3)
from demucs.pretrained import get_model
from demucs.apply import apply_model
m=get_model("htdemucs"); m.eval()
for f in sys.argv[1:]:
    wav,sr=sf.read(f,dtype='float32',always_2d=True)
    import torchaudio
    x=torch.tensor(wav.T)
    if sr!=m.samplerate: x=torchaudio.functional.resample(x,sr,m.samplerate)
    ref=x.mean(0); x=(x-ref.mean())/ (ref.std()+1e-8)
    with torch.no_grad(): out=apply_model(m,x[None],device='cpu',split=True,overlap=0.1,progress=False)[0]
    names=m.sources
    e={n:float((out[i]**2).mean()) for i,n in enumerate(names)}
    tot=sum(e.values())
    v=out[names.index('vocals')].mean(0).numpy()
    sec=m.samplerate
    per=[float(np.sqrt((v[i:i+sec]**2).mean())) for i in range(0,len(v)-sec,sec)]
    mix=x.mean(0).numpy()
    perm=[float(np.sqrt((mix[i:i+sec]**2).mean())) for i in range(0,len(mix)-sec,sec)]
    ratio=[20*np.log10(a/(b+1e-9)+1e-9) for a,b in zip(per,perm)]
    hot=[(i,round(r,1)) for i,r in enumerate(ratio) if r>-20]
    print("  seconds with vocal-stem > -20 dB of mix:", hot[:40], "count", len(hot))
    print(f, {k: round(10*np.log10(val/tot),1) for k,val in e.items()}, "vocal/mix per-sec dB: max %.1f, p90 %.1f, median %.1f"%(max(ratio),np.percentile(ratio,90),np.median(ratio)), flush=True)
