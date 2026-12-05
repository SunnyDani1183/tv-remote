from PIL import Image, ImageDraw, ImageFont
BLUE=(43,95,217); DARK=(20,37,79); W=(255,255,255)
def grad(w,h):
    im=Image.new("RGB",(w,h))
    d=ImageDraw.Draw(im)
    for y in range(h):
        t=y/(h-1); d.line([(0,y),(w,y)],fill=tuple(int(BLUE[i]+(DARK[i]-BLUE[i])*t) for i in range(3)))
    return im
def remote(d,ox,oy,s):
    # Koordinaten im 108er-Raster, s = Pixel pro Einheit, (ox,oy) = Pixel von Rasterpunkt 0,0
    P=lambda x,y:(ox+x*s,oy+y*s)
    d.rounded_rectangle([P(36,28),P(72,80)],radius=7*s,fill=W)
    d.ellipse([P(45,36),P(63,54)],fill=BLUE)
    d.ellipse([P(50.5,41.5),P(57.5,48.5)],fill=W)
    for x,y in((45,61),(57,61),(45,70),(57,70)):
        d.rectangle([P(x,y),P(x+6,y+5)],fill=BLUE)
SS=4
# Symbol 512: sichtbarer Bereich 18..90 des Rasters
im=grad(512*SS,512*SS); s=512*SS/72
remote(ImageDraw.Draw(im),-18*s,-18*s,s)
im.resize((512,512),Image.LANCZOS).save("symbol-512.png")
# Grafik 1024x500
im=grad(1024*SS,500*SS); d=ImageDraw.Draw(im); s=500*SS/96
remote(d,150*SS-54*s,250*SS-54*s,s)
f1=ImageFont.truetype("C:/Windows/Fonts/segoeuib.ttf",52*SS)
f2=ImageFont.truetype("C:/Windows/Fonts/segoeui.ttf",34*SS)
d.text((320*SS,160*SS),"TV · Receiver · Soundbar",font=f1,fill=W)
d.text((322*SS,250*SS),"Eine App fürs ganze Wohnzimmer",font=f2,fill=(220,230,255))
d.text((322*SS,300*SS),"EPG · Aufnahmen · ohne Cloud",font=f2,fill=(220,230,255))
im.resize((1024,500),Image.LANCZOS).save("grafik-1024x500-de.png")
im=grad(1024*SS,500*SS); d=ImageDraw.Draw(im)
remote(d,150*SS-54*s,250*SS-54*s,s)
d.text((320*SS,160*SS),"TV · Receiver · Soundbar",font=f1,fill=W)
d.text((322*SS,250*SS),"One app for your living room",font=f2,fill=(220,230,255))
d.text((322*SS,300*SS),"EPG · Recordings · No cloud",font=f2,fill=(220,230,255))
im.resize((1024,500),Image.LANCZOS).save("grafik-1024x500-en.png")
