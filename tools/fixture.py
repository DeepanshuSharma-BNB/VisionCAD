"""Generate a parallax sequence with three patterned planes at different depths.
HEVC is required by the Meta test device. No test assets enter the release.
"""
import math
import subprocess
from pathlib import Path
dest = Path("app/src/androidTest/assets")
dest.mkdir(parents=True, exist_ok=True)
target = dest/"motion.mp4"
# Each plane has its own travel proportional to inverse depth.
filters = (
    "color=c=0x30475e:s=580x360:r=15:d=18,drawgrid=w=31:h=28:t=2:c=0xabbbb5,"
    "noise=alls=42:all_seed=47,crop=360:360:x='110+42*sin(0.9*t)':y=0[wall];"
    "testsrc2=s=230x246:r=15:d=18,select='eq(n,0)',loop=loop=269:size=1:start=0,setpts=N/(15*TB)[rear];"
    "color=c=0xd99251:s=108x124:r=15:d=18,drawgrid=w=13:h=14:t=3:c=0x334049,noise=alls=39:all_seed=22[front];"
    "[wall][rear]overlay=x='65-69*sin(0.9*t)':y=54[a];"
    "[a][front]overlay=x='125-96*sin(0.9*t)':y=134,pad=360:640:0:140:color=0x132330,format=yuv420p"
)
subprocess.run(["ffmpeg","-v","error","-y","-filter_complex",filters,"-t","18","-r","15",
    "-c:v","libx265","-preset","fast","-crf","18","-tag:v","hvc1",str(target)],check=True)
