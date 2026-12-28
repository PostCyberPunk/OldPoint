"""Run real opening capture with native tile properties and ready mesh fixtures."""
import argparse
import importlib.util
import io
import json
import re
import struct
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def tiles(path):
    stream = io.BytesIO(path.read_bytes())
    assert stream.read(4) == b'tdef'
    integer = lambda: struct.unpack('<i', stream.read(4))[0]
    line = lambda: stream.readline().rstrip(b'\r\n').decode('utf-8')
    assert integer() == 1
    result = {}
    frames = {}
    for _ in range(integer()):
        name, image = line(), line()
        width, height, sheet, count = [integer() for _ in range(4)]
        for index in range(count):
            props = {}
            for _ in range(integer()):
                key, value = line(), line()
                props[key] = value
            if name == 'walls_commercial_01' and index in (32, 33, 40, 41):
                result[index] = props
            if (name == 'fixtures_doors_frames_01' and index in (*range(10), 24, 26)
                    or name == 'fixtures_bathroom_02' and index == 27
                    or name == 'industry_01' and index in (24, 25, 26, 27)
                    or name == 'location_shop_zippee_01' and index in range(48, 56)
                    or name == 'location_entertainment_theatre_01' and index == 176
                    or name == 'lighting_indoor_01' and index < 8):
                frames[f'{name}_{index}'] = props
    assert len(result) == 4
    assert len(frames) == 34
    return result, frames


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--jdk', type=Path, required=True)
    parser.add_argument('--tiles', type=Path, required=True)
    args = parser.parse_args()
    spec = importlib.util.spec_from_file_location('fixtures', ROOT / 'java/tests/run_cutaway_tests.py')
    fixtures = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(fixtures)
    stubs = dict(fixtures.STUBS)
    stubs['zombie/ZomboidFileSystem.java'] = '''package zombie;
public class ZomboidFileSystem {
 public static final ZomboidFileSystem instance=new ZomboidFileSystem();
 public String getModStorageDir(String mod){return System.getProperty("switch.test.root")+"/"+mod;}
}'''
    stubs['zombie/Lua/LuaManager.java'] = '''package zombie.Lua;
public class LuaManager {public static String getLuaCacheDir(){return System.getProperty("switch.test.root")+"/Lua";}}'''
    names = ('Layout', 'CaptureScan', 'ObjectBounds', 'OpeningEdge', 'NearbyFade', 'OpeningFade', 'SquareObjects',
             'SwitchIndicator', 'ObjectFade', 'ObjectOpacity', 'RoofEdges', 'RoofSelection', 'RoofAccents')
    product = ROOT / 'java/src/oldpoint/viewpoint'
    flags = set(re.findall(r'IsoFlagType\.(\w+)', '\n'.join((product / (n+'.java')).read_text() for n in names)))
    flags.update(('WallN', 'WallW', 'WallNW', 'WallSE'))
    stubs['zombie/iso/SpriteDetails/IsoFlagType.java'] = (
        'package zombie.iso.SpriteDetails; public enum IsoFlagType {' + ','.join(sorted(flags)) + '}')
    stubs['zombie/iso/SpriteDetails/IsoObjectType.java'] = '''package zombie.iso.SpriteDetails;
public enum IsoObjectType {wall,doorFrN,doorFrW,windowFN,windowFW,curtainN,curtainS,curtainW,curtainE}'''
    stubs['zombie/core/properties/PropertyContainer.java'] = '''package zombie.core.properties;
public class PropertyContainer {
 public final java.util.HashSet<Object> flags=new java.util.HashSet<>();
 public final java.util.HashMap<String,String> values=new java.util.HashMap<>();
 public void set(String k,String v){flags.add(k);values.put(k,v);}
 public String get(String k){return values.get(k);}
 public boolean has(String k){return flags.contains(k);}
 public boolean has(zombie.iso.SpriteDetails.IsoFlagType k){return flags.contains(k)||flags.contains(k.name());}
}'''
    stubs['zombie/iso/IsoDirections.java'] = 'package zombie.iso; public enum IsoDirections {N,S,E,W}'
    stubs['zombie/core/textures/TextureID.java'] = '''package zombie.core.textures;
public class TextureID {
 private final int id;
 public TextureID(){this(7);}
 public TextureID(int id){this.id=id;}
 public int getID(){return id;}
}'''
    stubs['zombie/core/textures/Texture.java'] = '''package zombie.core.textures;
public class Texture {public boolean isReady(){return true;} public TextureID getTextureId(){return new TextureID();}}'''
    stubs['zombie/iso/sprite/IsoSprite.java'] = '''package zombie.iso.sprite;
import zombie.iso.SpriteDetails.IsoObjectType;
public class IsoSprite {
 public String name,tilesetName; public int tileSheetIndex; public IsoObjectType type=IsoObjectType.wall;
 public viewpoint.packs.PackBind bind;
 public boolean noMesh;
 public final zombie.core.properties.PropertyContainer props=new zombie.core.properties.PropertyContainer();
 public zombie.core.properties.PropertyContainer getProperties(){return props;}
 public IsoObjectType getType(){return type;}
 public zombie.core.textures.Texture getTextureForCurrentFrame(zombie.iso.IsoDirections d,zombie.iso.IsoObject o){
  return new zombie.core.textures.Texture();}
}'''
    stubs['zombie/iso/sprite/IsoSpriteManager.java'] = '''package zombie.iso.sprite;
public class IsoSpriteManager {
 public static final IsoSpriteManager instance=new IsoSpriteManager();
 public final java.util.Map<String,IsoSprite> namedMap=new java.util.HashMap<>();
}'''
    stubs['zombie/iso/sprite/IsoSpriteInstance.java'] = '''package zombie.iso.sprite;
public class IsoSpriteInstance {public IsoSprite parentSprite;}'''
    stubs['zombie/iso/IsoObject.java'] = '''package zombie.iso;
import zombie.iso.sprite.*;
public class IsoObject {
 public int getContainerCount(){return 0;}
 public IsoSprite sprite,overlay; public IsoGridSquare square;
 public viewpoint.packs.PackBind provided;
 public java.util.ArrayList<IsoSpriteInstance> attached=new java.util.ArrayList<>();
 public IsoSprite getSprite(){return sprite;} public IsoSprite getOverlaySprite(){return overlay;}
 public java.util.ArrayList<IsoSpriteInstance> getAttachedAnimSprite(){return attached;}
 public IsoDirections getDir(){return IsoDirections.N;}
 public zombie.iso.SpriteDetails.IsoObjectType getType(){return sprite.getType();}
 public IsoGridSquare getSquare(){return square;}
 public boolean isFascia(){
  String edge=sprite.props.get("FasciaEdge");
  return edge!=null&&("NorthWestCorner".equals(edge)||square.getWall("North".equals(edge))==null);
 }
 public IsoGridSquare getFasciaAttachedSquare(){
  String edge=sprite.props.get("FasciaEdge");
  return IsoWorld.instance.getCell().getGridSquare(square.x-(edge.contains("West")?1:0),
     square.y-(edge.contains("North")?1:0),square.z+1);
 }
}'''
    stubs['zombie/iso/IsoGridSquare.java'] = stubs['zombie/iso/IsoGridSquare.java'].replace(
        'java.util.ArrayList<Object>', 'java.util.ArrayList<IsoObject>').replace(
        'public int x,y,z;', '''public int x,y,z;
    public Object getWallExcludingObject(boolean north,IsoObject excluded){
     Object w=getWall(north);return w==excluded?null:w;
    }''')
    stubs['zombie/iso/objects/IsoLightSwitch.java'] = '''package zombie.iso.objects;
public class IsoLightSwitch extends zombie.iso.IsoObject {
 public boolean lightRoom,show;
 public boolean shouldShowOnOverlay(){return show;}
}'''
    for name in ('IsoDoor', 'IsoWindow', 'IsoCurtain'):
        stubs[f'zombie/iso/objects/{name}.java'] = f'''package zombie.iso.objects;
public class {name} extends zombie.iso.IsoObject {{
 public boolean north; public {name}(boolean n){{north=n;}} public boolean getNorth(){{return north;}}
}}'''
    stubs['zombie/iso/objects/IsoThumpable.java'] = '''package zombie.iso.objects;
public class IsoThumpable extends IsoDoor {public IsoThumpable(){super(true);} public boolean isDoor(){return true;}}'''
    stubs['zombie/iso/objects/IsoTree.java'] = 'package zombie.iso.objects; public class IsoTree extends zombie.iso.IsoObject{}'
    stubs['viewpoint/render/PackModel.java'] = '''package viewpoint.render;
public class PackModel {public static final int RESIDENT=1; public int index=31,status=RESIDENT;
 public java.io.File obj;
 public int state(){return status;} public float[] bounds(){return new float[]{-.5f,0,-.05f,.5f,2.4494896f,.05f};}}'''
    stubs['viewpoint/packs/PackBind.java'] = '''package viewpoint.packs;
public class PackBind {public float x,y,z,scale=1; public viewpoint.render.PackModel model=new viewpoint.render.PackModel();
 public float cos=1,sin;
 public void place(float x,float y,float z,int turns,float[] out){out[0]=x;out[1]=y;out[2]=z;}
 public static int turns(zombie.iso.sprite.IsoSprite s){return 0;}}'''
    stubs['viewpoint/packs/ModelPacks.java'] = '''package viewpoint.packs;
public class ModelPacks {public static PackBind bind(zombie.iso.sprite.IsoSprite s){return s.bind;}
 public static PackBind bind(zombie.iso.IsoObject o,zombie.iso.sprite.IsoSprite s){
  return o.provided!=null?o.provided:s.bind;
 }}'''
    stubs['viewpoint/world/WorldMesher.java'] = '''package viewpoint.world;
public class WorldMesher {public static float rise(zombie.iso.IsoObject o){return 0;}
 public static float[] textureMapping(zombie.core.textures.Texture t){return new float[]{0,0,1,1};}}'''
    stubs['viewpoint/world/MapRoofs.java'] = '''package viewpoint.world;
public class MapRoofs {public static boolean vanilla(zombie.iso.sprite.IsoSprite s){return false;}}'''
    stubs['viewpoint/platform/GlProgram.java'] = '''package viewpoint.platform;
public class GlProgram {
 public boolean grouped;
 public final java.util.Map<String,Integer> values=new java.util.HashMap<>();
 public boolean has(String n){return grouped?n.startsWith("uOPAtlasPages["):n.equals("uOPAtlasIdentity");}
 public void setInt(String n,int v){
  if(!has(n))throw new AssertionError("Unexpected atlas uniform "+n);
  values.put(n,v);
 }
}'''
    stubs['oldpoint/viewpoint/CameraDrawing.java'] = '''package oldpoint.viewpoint;
class CameraDrawing {static boolean drawTopDown(){return true;}}'''
    stubs['oldpoint/viewpoint/ReadyMeshes.java'] = '''package oldpoint.viewpoint;
class ReadyMeshes {static float[] bounds(zombie.iso.sprite.IsoSprite s,zombie.core.textures.Texture t,
 zombie.iso.sprite.IsoSprite main){return s.noMesh?null:new float[]{-.5f,0,-.05f,.5f,2.4494896f,.05f};}}'''
    stubs['oldpoint/viewpoint/RoofModels.java'] = '''package oldpoint.viewpoint;
class RoofModels {
 static final int NEARBY_RADIUS=12;
 static boolean roofSprite(zombie.iso.sprite.IsoSprite s){
  return s.name!=null&&(s.name.startsWith("roofs_")||s.name.startsWith("walls_exterior_roofs"));
 }
 static boolean roofObject(zombie.iso.IsoObject o,zombie.iso.sprite.IsoSprite s,viewpoint.packs.PackBind b){
  return roofSprite(s);
 }
}'''
    stubs['oldpoint/viewpoint/OutdoorCutaway.java'] = '''package oldpoint.viewpoint;
class OutdoorCutaway {record Wall(int x,int y,int kind){}
 record Selection(java.util.List<Wall> walls,java.util.List<zombie.iso.BuildingDef> buildings,
                  java.util.List<Layout.Rect> eaves){
  Selection(java.util.List<Wall> walls,java.util.List<zombie.iso.BuildingDef> buildings){
   this(walls,buildings,java.util.List.of());
  }
  Selection(java.util.List<Wall> walls){this(walls,java.util.List.of());}
  boolean filtersRoofs(){return !buildings.isEmpty()||!eaves.isEmpty();}
  boolean roofOwner(zombie.iso.IsoGridSquare square,int x,int y){
   if(!eaves.isEmpty())return Layout.contains(eaves,x,y);
   return square.associatedBuilding==null||buildings.contains(square.associatedBuilding);
  }
  boolean opening(int x,int y,int kind){return walls.contains(new Wall(x,y,kind));}
 }}'''
    stubs['oldpoint/viewpoint/RoomBoundary.java'] = '''package oldpoint.viewpoint;
class RoomBoundary {record Run(int x,int y,int length,int kind){int face(float c){return 1;}}
 static java.util.List<Run> capture(java.util.List<Layout.Rect> r){return java.util.List.of();}}'''
    stubs['oldpoint/viewpoint/FurnitureOcclusion.java'] = '''package oldpoint.viewpoint;
class FurnitureOcclusion {static Context context(zombie.characters.IsoGameCharacter p,Layout.Sight e){return null;}
 static class Context {
  java.util.List<Layout.Rect> occupied(){return java.util.List.of();}
  boolean nearCurrent(int x,int y){return false;}
  boolean candidate(zombie.iso.IsoGridSquare s,zombie.iso.IsoObject o,zombie.iso.sprite.IsoSprite a){return false;}
  boolean doorCandidate(zombie.iso.IsoGridSquare s,OpeningEdge.Edge e){return false;}
  boolean nearWall(OpeningEdge.Edge e){return false;}
  float fade(zombie.iso.IsoGridSquare s,zombie.iso.IsoObject o,ObjectBounds b){return 0;}
  float doorFade(zombie.iso.IsoGridSquare s,ObjectBounds b){return 0;}
 }}'''
    properties, frames = tiles(args.tiles)
    cases = ''
    for index, props in properties.items():
        cases += f'case {index}: s.name="walls_commercial_01_{index}";\n'
        cases += ''.join('s.props.set('+json.dumps(k)+','+json.dumps(v)+');\n' for k, v in props.items())
        cases += 'break;\n'
    frame_cases = ''
    for name, props in frames.items():
        frame_cases += f'case "{name}":\n'
        for key, value in props.items():
            if key in ('doorFrN', 'doorFrW', 'wall'):
                frame_cases += f's.type=zombie.iso.SpriteDetails.IsoObjectType.{key};\n'
            else:
                frame_cases += f's.props.set({json.dumps(key)},{json.dumps(value)});\n'
        frame_cases += 'break;\n'
    test = '''package oldpoint.viewpoint;
import java.util.*;
import zombie.characters.IsoPlayer;
import zombie.iso.*;
import zombie.iso.objects.*;
import zombie.iso.sprite.*;
public class FullHeightWindowTest {
 static IsoSprite window(int id){var s=new IsoSprite();switch(id){CASES default:throw new AssertionError();}return s;}
 static IsoSprite frame(String name){
  var s=new IsoSprite();s.name=name;
  switch(name){FRAME_TILES default:throw new AssertionError(name);}
  return s;
 }
 static OpeningFade.Capture capture(IsoObject object,int kind){
  return capture(object,kind,true);
 }
 static OpeningFade.Capture capture(IsoObject object,int kind,boolean selected){
  return capture(object,kind,selected,List.of());
 }
 static OpeningFade.Capture capture(IsoObject object,int kind,boolean selected,List<Layout.Rect> dark){
  return capture(object,kind,selected,dark,false);
 }
 static OpeningFade.Capture capture(IsoObject object,int kind,boolean selected,List<Layout.Rect> dark,boolean indoors){
  IsoWorld.instance=new IsoWorld();OpeningFade.clear();
  var cell=IsoWorld.instance.getCell();var square=new IsoGridSquare();square.objects.clear();
  square.x=square.y=0;square.objects.add(object);object.square=square;cell.put(square);
  var player=new IsoPlayer();player.square=new IsoGridSquare();
  if(indoors)player.square.room=new zombie.iso.areas.IsoRoom();
  var eye=new Layout.Sight(.5f,1,.8f,.5f,-4,3,0);
  var outdoors=new OutdoorCutaway.Selection(selected?List.of(new OutdoorCutaway.Wall(0,0,kind)):List.of());
  OpeningFade.Capture result=null;
  for(int frame=0;frame<128;frame++){
   CaptureScan.startFrame();
   try{result=OpeningFade.capture(player,List.of(new Layout.Rect(-1,-1,4,4)),eye,indoors?null:outdoors,
      selected?Set.of(new OcclusionSnapshot.Wall(0,0,0,kind)):Set.of(),dark);}
   finally{CaptureScan.endFrame();}
  }
  return result;
 }
 static void half(String name,IsoObject object,int kind,int representations){
  var result=capture(object,kind);
  if(result.instances().size()!=representations||result.instances().stream().anyMatch(i->i.fade()!=.5f)){
   throw new AssertionError(name+": missing half-opacity source bindings, instances="+result.instances().size());
  }
  System.out.println("PASS "+name);
 }
 static void expect(String label,OpeningFade.Capture result,int count,float fade){
  if(result.instances().size()!=count||result.instances().stream().anyMatch(i->i.fade()!=fade)){
   throw new AssertionError(label+" expected "+count+" with fade "+fade+", got "+result.instances());
  }
 }
 static IsoGridSquare square(int x,int y,int z){
  var cell=IsoWorld.instance.getCell();
  var tile=cell.getGridSquare(x,y,z);
  if(tile==null){
   tile=new IsoGridSquare();tile.x=x;tile.y=y;tile.z=z;tile.objects.clear();cell.put(tile);
  }
  return tile;
 }
 static IsoObject fascia(int x,int y,int id){
  IsoObject part=id==176?new IsoLightSwitch():new IsoObject();
  part.sprite=frame((id==176?"location_entertainment_theatre_01_":"industry_01_")+id);
  var bind=new viewpoint.packs.PackBind();part.sprite.bind=bind;bind.model.index=id;
  if(id==24){bind.x=-.383f;bind.y=.103f;bind.z=.1086f;}
  part.square=square(x,y,0);part.square.objects.add(part);
  return part;
 }
 static RoofEdges.Capture trim(IsoPlayer player,List<Layout.Rect> regions,OutdoorCutaway.Selection outside){
  RoofEdges.Capture result=null;
  for(int i=0;i<128;i++){
   CaptureScan.startFrame();
   try{result=RoofEdges.capture(player,regions,1,outside);}
   finally{CaptureScan.endFrame();}
  }
  return result;
 }
 static IsoObject piece(int x,int y,int z,String name,int packed){
  var part=new IsoObject();part.square=square(x,y,z);part.square.objects.add(part);
  part.sprite=new IsoSprite();part.sprite.name=name;
  if(packed>0){part.sprite.bind=new viewpoint.packs.PackBind();part.sprite.bind.model.index=packed;}
  return part;
 }
 static void roofAccents(){
  IsoWorld.instance=new IsoWorld();RoofEdges.clear();OpeningFade.clear();
  var player=new IsoPlayer();player.x=8018.5f;player.y=11234.5f;player.square=square(8018,11234,0);
  var store=new BuildingDef();var neighbour=new BuildingDef();
  var regions=List.of(new Layout.Rect(8017,11230,3,9));
  var outside=new OutdoorCutaway.Selection(List.of(),List.of(store));
  // GigaMart. A lower storey sprite can be one square beyond the selected slope.
  piece(8019,11234,1,"roofs_02_5",0).square.associatedBuilding=store;
  piece(8020,11234,0,"roofs_accents_01_22",22).square.associatedBuilding=neighbour;
  piece(8020,11234,0,"roofs_accents_30_01_22",122); // same suffix, different direction
  piece(8020,11234,0,"roofs_accents_01_41",41); // same anchor, no same-level support
  piece(8020,11235,0,"roofs_accents_01_47",47);
  piece(8018,11237,1,"roofs_02_0",0);
  piece(8018,11238,0,"roofs_accents_30_01_22",222);
  square(8019,11232,1).props.set("solidfloor","");
  piece(8020,11232,0,"roofs_accents_30_01_6",106);
  piece(8019,11233,1,"roofs_02_5",0).square.associatedBuilding=neighbour;
  piece(8020,11233,0,"roofs_accents_01_22",322);
  piece(8020,11234,1,"roofs_accents_30_01_8",108);
  piece(8017,11231,1,"roofs_accents_01_41",141); // cannot be its own roof
  piece(8018,11236,0,"roofs_accents_01_40",40);
  square(8018,11235,0).props.set("solidfloor","");
  square(8019,11238,1).associatedBuilding=store;
  piece(8020,11238,1,"walls_exterior_roofs_09_8",0).square.associatedBuilding=store;
  piece(8020,11238,1,"roofs_accents_01_36",36);
  piece(8017,11235,1,"roofs_02_55",0);
  piece(8017,11235,0,"roofs_accents_01_45",45);
  square(8017,11237,1).props.set("solidfloor","");
  piece(8017,11237,0,"roofs_accents_01_45",145);
  var cut=trim(player,regions,outside);
  var ids=cut.fascia().stream().map(i->i.model()).sorted().toList();
  if(!ids.equals(List.of(22,36,45,47,106,108,222)))throw new AssertionError("Wrong accent owners "+ids);
  if(cut.edges().stream().noneMatch(e->e.x()<8020.5f&&e.x2()>8020.5f&&e.y()<11234.5f
       &&e.y2()>11234.5f&&e.up()<.1f))throw new AssertionError("Missing GigaMart tile art");
  if(!trim(player,List.of(new Layout.Rect(8017,11230,1,1)),outside).fascia().isEmpty()){
   throw new AssertionError("Stale trim after leaving the canopy");
  }
  IsoWorld.instance=new IsoWorld();RoofEdges.clear();
  player.square=square(8018,11234,0);
  regions=List.of(new Layout.Rect(8017,11230,3,21));
  outside=new OutdoorCutaway.Selection(List.of(),List.of(),regions);
  for(int y=11229;y<=11251;y++){
   piece(8019,y,1,"roofs_02_5",0);
   piece(8020,y,0,"roofs_accents_01_22",0);
  }
  var strip=trim(player,regions,outside);
  for(int y=11229;y<=11251;y++){
   final float cy=y+.5f;
   boolean hidden=strip.edges().stream().anyMatch(e->e.x()<8020.5f&&e.x2()>8020.5f
       &&e.y()<cy&&e.y2()>cy&&e.up()<.1f);
   if(hidden!=(y>=11230&&y<=11250))throw new AssertionError("GigaMart eave at y="+y);
  }
  System.out.println("PASS roof accents: upper, flat, same storey, outer gable, corner and owner changes");
 }
 static void storefronts(){
  IsoWorld.instance=new IsoWorld();RoofEdges.clear();
  var player=new IsoPlayer();player.x=8162.5f;player.y=11326.5f;player.square=square(8162,11326,0);
  var porch=List.of(new Layout.Rect(8163,11316,2,29));
  var outside=new OutdoorCutaway.Selection(List.of(),List.of(),porch);
  // Rosewood mechanic. These red strips supply their own cutW and have no FasciaEdge.
  for(int y=11316;y<=11344;y++){
   piece(8164,y,1,"roofs_shallow_01_72",0);
   piece(8165,y,1,"roofs_accents_01_18",18);
   var strip=piece(8165,y,0,"location_shop_zippee_01_48",0);
   strip.sprite=frame(strip.sprite.name);
   strip.sprite.bind=new viewpoint.packs.PackBind();strip.sprite.bind.model.index=48;
   strip.square.westWall=y<11318||y==11344?new Object():strip;
   if(strip.isFascia())throw new AssertionError("Zippee fixture unexpectedly native");
  }
  for(int id=52;id<=55;id++)piece(8165,11320,0,"location_shop_zippee_01_"+id,id);
  piece(8165,11320,0,"location_shop_zippee_01_47",47);
  piece(8165,11345,0,"location_shop_zippee_01_50",50);
  piece(8164,11345,0,"location_shop_zippee_01_49",49);
  var garage=trim(player,porch,outside);
  var red=garage.fascia().stream().filter(i->i.model()==48).toList();
  if(red.size()!=26||red.stream().anyMatch(i->i.y()<11318||i.y()>=11344||i.x()!=8165.5f||i.up()!=0)
     ||garage.fascia().stream().filter(i->i.model()==18).count()!=29
     ||garage.fascia().stream().noneMatch(i->i.model()==49)
     ||garage.fascia().stream().noneMatch(i->i.model()==50)
     ||garage.fascia().size()!=57)throw new AssertionError("Incorrect garage trim "+garage.fascia());
  if(!trim(player,List.of(new Layout.Rect(8163,11316,1,29)),outside).fascia().isEmpty()){
   throw new AssertionError("Garage trim detached from selected roof");
  }

  IsoWorld.instance=new IsoWorld();RoofEdges.clear();
  player.x=8081.5f;player.y=11347.5f;player.square=square(8081,11347,0);
  var shop=List.of(new Layout.Rect(8072,11334,11,2),new Layout.Rect(8081,11336,2,20));
  // Entrance, recessed edge and inner corner of Spiffo's. Use the binding supplied for this object.
  piece(8082,11347,1,"roofs_02_54",0);
  var east=fascia(8083,11347,24);
  east.provided=new viewpoint.packs.PackBind();east.provided.model.index=124;
  east.provided.model.status=0;east.provided.x=-.383f;east.sprite.noMesh=true;
  var neon=fascia(8083,11347,176);neon.sprite.noMesh=true;
  piece(8072,11334,1,"roofs_02_54",0);fascia(8072,11334,27);
  piece(8072,11335,1,"roofs_02_54",0);fascia(8072,11335,24);
  piece(8073,11334,1,"roofs_02_54",0);fascia(8073,11334,25);
  square(8075,11334,1).props.set("solidfloor","");
  fascia(8075,11334,25); // ordinary floor overhead, no roof art
  var green=trim(player,shop,null);
  var ids=green.fascia().stream().map(i->i.model()).sorted().toList();
  if(!ids.equals(List.of(24,25,27,124,176)))throw new AssertionError("Spiffo's canopy "+ids);
  if(green.fascia().stream().noneMatch(i->i.model()==124&&i.x()==8083.5f-.383f)
     ||green.edges().stream().noneMatch(e->e.x()<8083.5f&&e.x2()>8083.5f&&e.up()>1.8f&&e.up2()>2.55f)){
   throw new AssertionError("Missing supplied model or high fallback for uncached shop trim");
  }
  // VP draws the same sprites as attachments or overlays with independent model bindings.
  RoofEdges.clear();
  east.square.objects.remove(east);
  var host=piece(8083,11347,0,"blends_street_01_55",555);
  var part=new IsoSpriteInstance();part.parentSprite=east.sprite;host.attached.add(part);
  host.provided=east.provided;
  piece(8076,11334,1,"roofs_02_54",0);
  var other=piece(8076,11334,0,"blends_street_01_55",655);
  other.overlay=frame("industry_01_25");other.overlay.bind=new viewpoint.packs.PackBind();
  other.overlay.bind.model.index=125;
  var parts=trim(player,shop,null);
  if(!parts.fascia().stream().map(i->i.model()).sorted().toList().equals(List.of(24,24,25,27,125,176))){
   throw new AssertionError("Wrong model for shop overlay "+parts.fascia());
  }
  RoofEdges.clear();host.square.westWall=host;other.square.northWall=other;
  // The entrance wall now supports both its attached strip and the independent neon light.
  var free=trim(player,shop,null).fascia().stream().map(i->i.model()).sorted().toList();
  if(!free.equals(List.of(24,25,27)))throw new AssertionError("Trim mounted on physical walls "+free);
  System.out.println("PASS Spiffo's recessed green fascia and mechanic red overhang, retaining wall and base trim");
 }
 static void shopFascia(){
  IsoWorld.instance=new IsoWorld();RoofEdges.clear();OpeningFade.clear();
  var player=new IsoPlayer();player.x=8082.5f;player.y=11356.5f;player.square=square(8082,11356,0);
  var store=new BuildingDef();var neighbour=new BuildingDef();
  // Last two tiles of Spiffo's upper canopy. West, north and NW corner point into the selected strip.
  square(8082,11356,1).associatedBuilding=store;
  square(8082,11357,1).associatedBuilding=store;
  square(8082,11356,1).props.set("solidfloor","");
  square(8082,11357,1).props.set("solidfloor","");
  var east=fascia(8083,11356,24);east.square.associatedBuilding=neighbour;
  var neon=fascia(8083,11356,176);
  var south=fascia(8082,11358,25);
  var corner=fascia(8083,11358,26);
  var wall=fascia(8083,11357,24);wall.square.westWall=new Object();
  square(8082,11355,1).associatedBuilding=store;
  fascia(8083,11355,24).sprite.bind=east.sprite.bind;
  square(8081,11357,1).associatedBuilding=neighbour;
  square(8081,11357,1).props.set("solidfloor","");
  fascia(8081,11358,25).sprite.bind=south.sprite.bind;
  var regions=List.of(new Layout.Rect(8081,11356,2,2));
  var outside=new OutdoorCutaway.Selection(List.of(new OutdoorCutaway.Wall(8083,11357,2)),List.of(store));
  var eye=new Layout.Sight(player.x,player.y,.8f,8095,11370,14,0);
  OpeningFade.Capture openings=null;
  for(int i=0;i<128;i++){
   openings=OpeningFade.capture(player,regions,eye,outside,Set.of(new OcclusionSnapshot.Wall(8083,11357,0,2)),
       List.of());
  }
  if(openings.instances().size()!=2||openings.instances().stream().anyMatch(part->part.owner()!=wall)){
   throw new AssertionError("Only trim on a physical wall should follow ordinary opening fades "+openings);
  }
  var roof=trim(player,regions,outside);
  if(roof.fascia().size()!=4)throw new AssertionError("Wrong canopy selection "+roof.fascia());
  for(var part:List.of(east,neon,south,corner)){
   int x=part.square.x,y=part.square.y;var b=part.sprite.bind;
   if(roof.fascia().stream().noneMatch(i->i.model()==b.model.index&&i.owner()==null&&i.fade()==1f
       &&i.x()==x+.5f+b.x&&i.y()==y+.5f+b.y&&i.up()==b.z)){
    throw new AssertionError("Missing packed fascia root "+part.sprite.name);
   }
   if(roof.edges().stream().noneMatch(e->e.atlas()==7&&e.x()<x+.5f&&e.x2()>x+.5f&&e.y()<y+.5f&&e.y2()>y+.5f)){
    throw new AssertionError("Missing fallback tile "+part.sprite.name);
   }
  }
  for(var tile:List.of(wall.square,square(8083,11355,0),square(8081,11358,0))){
   if(roof.edges().stream().anyMatch(e->e.x()<tile.x+.5f&&e.x2()>tile.x+.5f&&e.y()<tile.y+.5f&&e.y2()>tile.y+.5f)){
    throw new AssertionError("Unselected trim was hidden "+tile.x+","+tile.y);
   }
  }
  var combined=roof.apply(openings);
  if(combined.instances().size()!=6||!combined.instances().subList(0,4).equals(roof.fascia())
      ||!combined.instances().subList(4,6).equals(openings.instances())
      ||!combined.furniture().equals(openings.furniture())){
   throw new AssertionError("Fascia precedence or pre-existing openings lost");
  }
  var indoor=trim(player,List.of(new Layout.Rect(8082,11356,1,2)),null);
  if(!indoor.fascia().equals(roof.fascia()))throw new AssertionError("Indoor canopy mismatch");
  corner.sprite.bind=null;
  var tileOnly=trim(player,regions,outside);
  if(tileOnly.fascia().size()!=3||!tileOnly.edges().equals(roof.edges())){
   throw new AssertionError("Tile-only corner lost or stale packed model retained");
  }
  var empty=trim(player,List.of(),outside);
  if(!empty.edges().isEmpty()||empty.apply(openings)!=openings)throw new AssertionError("Stale canopy");
  System.out.println("PASS shop fascia, attached corners, neighbouring models and ordinary wall trim");
 }
 static void atlasPages(){
  var group=new viewpoint.platform.GlProgram();
  group.grouped=true;
  OpeningFade.program(group);
  for(int i=0;i<8;i++)OpeningFade.atlasBound(64+i,new zombie.core.textures.TextureID(101+i));
  OpeningFade.atlasBound(63,new zombie.core.textures.TextureID(800));
  OpeningFade.atlasBound(72,new zombie.core.textures.TextureID(900));
  OpeningFade.atlasBound(64,new zombie.core.textures.TextureID(700));
  if(group.values.size()!=8)throw new AssertionError("Wrong atlas page count");
  for(int i=0;i<8;i++){
   if(group.values.get("uOPAtlasPages["+i+"]")!=(i==0?700:101+i))throw new AssertionError("Atlas slot "+i);
  }
  var single=new viewpoint.platform.GlProgram();
  OpeningFade.program(single);
  OpeningFade.atlasBound(0,new zombie.core.textures.TextureID(70));
  if(single.values.get("uOPAtlasIdentity")!=70)throw new AssertionError("Single-page atlas");
  System.out.println("PASS independent shell atlas slots and single-page rebinding");
 }
 static void blackFrames(){
  var owner=List.of(new Layout.Rect(0,0,1,1));
  for(int id=0;id<10;id++){
   var object=new IsoObject();object.sprite=frame("fixtures_doors_frames_01_"+id);
   int kind=id%2==0?2:1;
   var opposite=List.of(new Layout.Rect(kind==1?0:-1,kind==1?-1:0,1,1));
   var beside=List.of(new Layout.Rect(kind==1?-1:0,kind==1?0:-1,1,1));
   expect("dark owner "+id,capture(object,kind,true,owner),1,1f);
   object.sprite.bind=new viewpoint.packs.PackBind();
   var dark=capture(object,kind,true,opposite);
   expect("dark opposite "+id,dark,2,1f);
   if(!dark.furniture().isEmpty()||dark.instances().stream().anyMatch(i->i.owner()!=null)){
    throw new AssertionError("Frame blackout leaked to its owner "+id);
   }
   expect("other edge "+id,capture(object,kind,true,beside),2,.5f);
   expect("bright "+id,capture(object,kind),2,.5f);
   expect("indoors "+id,capture(object,kind,true,opposite,true),2,.5f);
   expect("unselected "+id,capture(object,kind,false,opposite),2,0f);
   expect("wrong axis "+id,capture(object,3-kind,true,owner),2,0f);
  }
  var host=new IsoObject();host.sprite=new IsoSprite();host.sprite.name="walls_exterior_house_01_0";
  host.sprite.props.set("WallN","");host.overlay=frame("fixtures_doors_frames_01_1");
  var overlay=capture(host,1,true,owner);
  expect("frame overlay only",overlay,1,1f);
  if(!overlay.furniture().isEmpty()||overlay.instances().get(0).owner()!=null){
   throw new AssertionError("Frame overlay changed the supporting wall");
  }
  for(int id:new int[]{24,26}){
   var wall=new IsoObject();wall.sprite=frame("fixtures_doors_frames_01_"+id);
   var result=capture(wall,id==24?2:1,true,owner);
   if(result.instances().stream().anyMatch(i->i.fade()==1f)){
    throw new AssertionError("Combined double-door wall hidden "+id);
   }
  }
  for(String flag:new String[]{"WallN","WallW","WallNW","WallSE","DoorWallN","DoorWallW"}){
   var combined=new IsoObject();combined.sprite=frame("fixtures_doors_frames_01_1");
   combined.sprite.props.set(flag,"");
   if(capture(combined,1,true,owner).instances().stream().anyMatch(i->i.fade()==1f)){
    throw new AssertionError("Structural flag ignored "+flag);
   }
  }
  var toilet=new IsoObject();toilet.sprite=frame("fixtures_bathroom_02_27");
  expect("non-frame with doorFrN type",capture(toilet,1,true,owner),1,.5f);
  var door=new IsoDoor(true);door.sprite=new IsoSprite();door.sprite.name="fixtures_doors_01_0";
  door.overlay=frame("fixtures_doors_frames_01_1");
  expect("real door with overlay",capture(door,1,true,owner),2,.5f);
  var window=new IsoWindow(true);window.sprite=window(33);
  expect("real window",capture(window,1,true,owner),1,.5f);
  System.out.println("PASS independent outdoor door frames, black-room boundaries and exclusions");
 }
 static void checkIndicator(OpeningFade.Capture snapshot,int code,float fade){
  long count=snapshot.instances().stream().filter(i->i.indicator()!=0).count();
  if(count!=(code==0?0:1)||snapshot.instances().stream().anyMatch(i->i.indicator()!=0&&
      (i.indicator()!=code||i.model()!=31||i.owner()==null||Math.abs(i.fade()-fade)>.0001f))){
   throw new AssertionError("Expected one indicator for "+code+" at fade "+fade+": "+snapshot.instances());
  }
 }
 static void switchIndicators(){
  for(int tile=0;tile<8;tile++){
   var light=new IsoLightSwitch();light.lightRoom=true;light.show=true;
   var sprite=frame("lighting_indoor_01_"+tile);light.sprite=sprite;
   sprite.tilesetName="lighting_indoor_01";sprite.tileSheetIndex=tile;
   var bind=new viewpoint.packs.PackBind();sprite.bind=bind;
   var file=new java.io.File("assets/vp-extra/"+sprite.name+"/switch.obj");bind.model.obj=file;
   String mask="lighting_indoor_01_on_"+tile;
   IsoSpriteManager.instance.namedMap.put(mask,new IsoSprite());
   int kind=tile%2+1,code=(tile&2)==0?tile+1:0;
   var plain=capture(light,kind,false,List.of(),true);
   checkIndicator(plain,code,0);
   var cell=new Object();var player=new Object();ObjectFade.clear();
   var opaque=ObjectFade.capture(plain,cell,player,0,0);
   checkIndicator(opaque,code,0);
   if(!opaque.furniture().isEmpty()||opaque.instances().size()!=(code==0?0:1)){
    throw new AssertionError("Opaque switch created spurious fade or atlas binding");
   }
   if(code==0)continue;
   var selected=capture(light,kind);
   checkIndicator(selected,code,.5f);
   var fading=ObjectFade.capture(selected,cell,player,0,200_000_000L);
   checkIndicator(fading,code,.2f);
   if(fading.instances().size()!=2)throw new AssertionError("Duplicated packed switch while fading");
   checkIndicator(ObjectFade.capture(plain,cell,player,0,210_000_000L),code,.165f);
   checkIndicator(ObjectFade.capture(plain,cell,player,0,300_000_000L),code,0);
   ObjectFade.capture(selected,cell,player,0,500_000_000L);
   checkIndicator(ObjectFade.capture(new OpeningFade.Capture(List.of(),Map.of()),cell,player,0,510_000_000L),0,0);
   light.show=false;checkIndicator(capture(light,kind),0,0);
   light.show=true;light.lightRoom=false;checkIndicator(capture(light,kind),0,0);
   light.lightRoom=true;bind.scale=1.1f;checkIndicator(capture(light,kind),0,0);
   bind.scale=1;bind.model.obj=new java.io.File("another-pack/"+sprite.name+"/switch.obj");
   checkIndicator(capture(light,kind),0,0);
   bind.model.obj=file;IsoSpriteManager.instance.namedMap.remove(mask);
   checkIndicator(capture(light,kind),0,0);
   IsoSpriteManager.instance.namedMap.put(mask,new IsoSprite());
   sprite.props.flags.remove("HasLightOnSprite");checkIndicator(capture(light,kind),0,0);
   sprite.props.set("HasLightOnSprite","");sprite.bind=null;
   checkIndicator(capture(light,kind),0,0);
  }
  System.out.println("PASS native switch masks, verified VP models, opacity transitions and missing sources");
 }
 static void livingProps(boolean disabled){
  int[] angles={0,-90,90,180,0,-90,180,90};
  float[] dx={0,0,0,-.125f,0,0,-.1275f,0};
  float[] dy={0,.5612f,-.6275f,0,0,-.6862f,0,.62f};
  for(int tile:new int[]{4,5,0,1,2,3,6,7}){
   var light=new IsoLightSwitch();light.lightRoom=true;light.show=true;
   var sprite=frame("lighting_indoor_01_"+tile);light.sprite=sprite;
   sprite.tilesetName="lighting_indoor_01";sprite.tileSheetIndex=tile;
   var bind=new viewpoint.packs.PackBind();sprite.bind=bind;
   String group=tile<4?"g1":"g2";
   var file=new java.io.File("media/modelpacks/livingprops/lp_sw_base_"+group+"_S.obj");
   bind.model.obj=file;bind.x=dx[tile];bind.y=dy[tile];
   bind.cos=(float)Math.cos(Math.toRadians(angles[tile]));
   bind.sin=(float)Math.sin(Math.toRadians(angles[tile]));
   int kind=angles[tile]%180==0?1:2, code=disabled?0:9+tile;
   var plain=capture(light,kind,false,List.of(),true);
   checkIndicator(plain,code,0);
   ObjectFade.clear();var cell=new Object();var player=new Object();
   var opaque=ObjectFade.capture(plain,cell,player,0,0);
   checkIndicator(opaque,code,0);
   if(disabled)continue;
   var part=opaque.instances().get(0);
   if(part.x()!=.5f+dx[tile]||part.y()!=.5f+dy[tile])throw new AssertionError("Wrong switch root "+tile);
   if(tile==4||tile==5){
    var cut=capture(light,kind);
    checkIndicator(cut,code,.5f);
    checkIndicator(ObjectFade.capture(cut,cell,player,0,200_000_000L),code,.2f);
   }
   light.show=false;
   checkIndicator(ObjectFade.capture(capture(light,kind,false,List.of(),true),cell,player,0,210_000_000L),0,0);
   light.show=true;
   sprite.props.flags.remove("HasLightOnSprite");
   checkIndicator(capture(light,kind,false,List.of(),true),code,0);
   light.overlay=new IsoSprite();
   for(String prefix:List.of("lp_swled_","lp_swon_","lp_swoff_")){
    light.overlay.name=prefix+tile;
    checkIndicator(capture(light,kind,false,List.of(),true),0,0);
   }
   light.overlay=null;light.lightRoom=false;
   checkIndicator(capture(light,kind,false,List.of(),true),0,0);
   light.lightRoom=true;bind.scale=2;
   checkIndicator(capture(light,kind,false,List.of(),true),0,0);
   bind.scale=1;bind.model.obj=new java.io.File("other/"+file.getName());
   checkIndicator(capture(light,kind,false,List.of(),true),0,0);
   bind.model.obj=file;bind.cos=0;bind.sin=0;
   checkIndicator(capture(light,kind,false,List.of(),true),0,0);
  }
  System.out.println("PASS Living Props switches, transformed roots, state and overlay ownership, disabled="+disabled);
 }
 public static void main(String[] args){
  livingProps(args.length>0);
  if(args.length>0)return;
  switchIndicators();
  atlasPages();
  blackFrames();
  shopFascia();
  storefronts();
  roofAccents();
  for(String label:new String[]{"Painting","Picture","Notices","Newspaper","Torn Poster"}){
   var art=new IsoObject();art.sprite=new IsoSprite();art.sprite.name="wall_decor_01_0";
   art.sprite.props.set("CustomName",label);art.sprite.props.set("MoveType","WallObject");
   art.sprite.props.set("Facing","S");
   var dark=List.of(new Layout.Rect(0,0,1,1));
   var hidden=capture(art,1,false,dark);
   if(hidden.instances().isEmpty()||hidden.instances().stream().anyMatch(i->i.fade()!=1f||i.owner()!=null))
    throw new AssertionError("Intact wall in dark room "+label);
   var bright=capture(art,1,false,List.of(new Layout.Rect(0,-1,1,1)));
   if(bright.instances().stream().anyMatch(i->i.fade()>0))throw new AssertionError("Bright side "+label);
   var host=new IsoObject();host.sprite=new IsoSprite();host.sprite.name="walls_exterior_house_01_0";
   host.sprite.props.set("WallN","");host.overlay=art.sprite;
   var overlay=capture(host,1,false,dark);
   if(overlay.instances().size()!=1||overlay.instances().get(0).fade()!=1f||overlay.furniture().containsKey(host))
    throw new AssertionError("Overlay changed supporting wall "+label);
   System.out.println("PASS dark room, shared wall and overlay "+label);
  }
  for(String key:new String[]{"papernotices_01_1","trash_walls_01_3","location_community_medical_01_156"}){
   var note=new IsoObject();note.sprite=new IsoSprite();note.sprite.name=key;
   note.sprite.props.set("CustomName","Notices");note.sprite.props.set("MoveType","WallObject");
   note.sprite.props.set("Facing","S");
   var cut=capture(note,1);
   if(cut.instances().isEmpty()||cut.instances().stream().anyMatch(i->i.fade()!=1f))
    throw new AssertionError("Missing notice fade "+key);
   if(capture(note,1,false).instances().stream().anyMatch(i->i.fade()>0))
    throw new AssertionError("Uncut notice hidden "+key);
   System.out.println("PASS notice follows wall "+key);
  }
  var door=new IsoDoor(true);door.sprite=new IsoSprite();door.sprite.name="fixtures_doors_01_0";
  half("door control",door,1,1);
  for(int id:new int[]{32,33,40,41}){
   boolean north=id==33||id==41;var w=new IsoWindow(north);w.sprite=window(id);
   half("native glass window "+id,w,north?1:2,1);
   w.sprite.bind=new viewpoint.packs.PackBind();
   half("resident pack plus native glass window "+id,w,north?1:2,2);
   if(capture(w,north?1:2,false).instances().stream().anyMatch(i->i.fade()!=0)){
    throw new AssertionError("Unselected window retained a fade binding "+id);
   }
   System.out.println("PASS unselected native glass window has no fade binding "+id);
   var pane=new IsoObject();pane.sprite=window(id);
   half("glass source without IsoWindow wrapper "+id,pane,north?1:2,1);
  }
  var wall=new IsoObject();wall.sprite=new IsoSprite();wall.sprite.name="walls_exterior_house_01_0";
  wall.sprite.props.set("WallN","");
  if(!capture(wall,1).instances().isEmpty())throw new AssertionError("Opaque wall became an opening");
  System.out.println("PASS opaque structural wall stays on wall cutaway");
  wall.sprite.props.set("MaterialType","Brick");wall.sprite.props.set("windowN","");
  if(!capture(wall,1).instances().isEmpty())throw new AssertionError("Combined opaque wall became transparent");
  System.out.println("PASS combined opaque window wall stays structural");
 }
}'''.replace('CASES', cases).replace('FRAME_TILES', frame_cases)
    stubs['oldpoint/viewpoint/FullHeightWindowTest.java'] = test
    out = ROOT / 'java/build/opening-fixtures'
    classes = out / 'classes'
    classes.mkdir(parents=True, exist_ok=True)
    sources = []
    for name, text in stubs.items():
        path = out / 'src' / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding='utf-8')
        sources.append(str(path))
    (out / 'native-window-properties.json').write_text(json.dumps(properties, indent=2), encoding='utf-8')
    sources += [str(product / (n+'.java')) for n in names]
    subprocess.run([str(args.jdk/'bin/javac.exe'), '--release', '17', '-encoding', 'UTF-8',
                    '-d', str(classes), *sources], check=True)
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        cmd = [str(args.jdk/'bin/java.exe'), '-Dswitch.test.root='+tmp, '-cp', str(classes),
               'oldpoint.viewpoint.FullHeightWindowTest']
        subprocess.run(cmd, check=True)
        for folder in ('Lua', 'viewpointlivingprops'):
            marker = Path(tmp)/folder/'ViewpointLivingProps_switch_led_off.txt'
            marker.parent.mkdir()
            marker.touch()
            subprocess.run(cmd+['disabled'], check=True)
            marker.unlink()


if __name__ == '__main__':
    main()
