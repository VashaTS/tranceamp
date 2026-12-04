import os,sys,time,json
os.environ["ACESTEP_CHECKPOINTS_DIR"]="/workspace/trance-gen-work/models"
os.environ["ACESTEP_INIT_LLM"]="false"
sys.path.insert(0,"/workspace/trance-gen-work/acestep15")
import torch
torch.set_num_threads(8)
from acestep.handler import AceStepHandler
from acestep.llm_inference import LLMHandler
from acestep.inference import GenerationParams, GenerationConfig, generate_music
jobs=json.load(open(sys.argv[1]))
outdir=sys.argv[2]; os.makedirs(outdir,exist_ok=True)
dit=AceStepHandler()
t=time.time()
print(dit.initialize_service(project_root="/workspace/trance-gen-work/acestep15",config_path="acestep-v15-turbo",device="cpu"),flush=True)
print("init",time.time()-t,flush=True)
llm=LLMHandler()
for j in jobs:
    if os.path.exists(os.path.join(outdir,j["id"]+".flac")): continue
    t=time.time()
    p=GenerationParams(caption=j["prompt"],lyrics="[Instrumental]",instrumental=True,bpm=j.get("bpm"),keyscale=j.get("key",""),timesignature="4",
        duration=j["duration"],inference_steps=8,seed=j["seed"],thinking=False,use_cot_metas=False,use_cot_caption=False,use_cot_language=False,
        fade_in_duration=j.get("fade_in",0.0),fade_out_duration=j.get("fade_out",3.0))
    c=GenerationConfig(batch_size=1,audio_format="flac",use_random_seed=False,seeds=[j["seed"]])
    r=generate_music(dit,llm,p,c,save_dir=outdir+"/raw")
    print(j["id"],"ok" if r.success else r.error,time.time()-t,flush=True)
    if r.success:
        os.rename(r.audios[0]["path"],os.path.join(outdir,j["id"]+".flac"))
