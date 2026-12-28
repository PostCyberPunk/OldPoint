package oldpoint.viewpoint;

import java.io.File;
import viewpoint.packs.PackBind;
import zombie.Lua.LuaManager;
import zombie.ZomboidFileSystem;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoLightSwitch;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;

/** Native room-switch state on known VP Extra and Living Props faceplates. */
final class SwitchIndicator {
    private SwitchIndicator() {}

    // Living Props reads this preference at startup. Check once, only if its model is actually used.
    private static final class LivingProps {
        private static final String OFF = "ViewpointLivingProps_switch_led_off.txt";
        static final boolean ENABLED =
                !new File(ZomboidFileSystem.instance.getModStorageDir("viewpointlivingprops"), OFF).isFile()
                        && !new File(LuaManager.getLuaCacheDir(), OFF).isFile();
    }

    static int capture(IsoObject object, IsoSprite sprite, PackBind bind) {
        if (!(object instanceof IsoLightSwitch light) || !light.lightRoom || bind.model.obj == null
                || bind.scale != 1) {
            return 0;
        }
        int tile = sprite.tileSheetIndex;
        if (tile < 0 || tile > 7 || !"lighting_indoor_01".equals(sprite.tilesetName)
                || !sprite.name.equals("lighting_indoor_01_" + tile)) {
            return 0;
        }
        String path = bind.model.obj.getPath().replace('\\', '/');
        String plate = "modelpacks/livingprops/lp_sw_base_" + (tile < 4 ? "g1" : "g2") + "_S.obj";
        if (path.equals(plate) || path.endsWith("/" + plate)) {
            // Living Props can remove HasLightOnSprite and supply the entire lever/LED itself.
            // The base alone has a grey lens, even for faces without a vanilla 2D overlay.
            var overlay = object.getOverlaySprite();
            if (overlay != null && (("lp_swled_" + tile).equals(overlay.name)
                    || ("lp_swon_" + tile).equals(overlay.name) || ("lp_swoff_" + tile).equals(overlay.name))) {
                return 0;
            }
            boolean aligned = switch (tile) {
                case 0, 4 -> bind.cos == 1 && bind.sin == 0;
                case 1, 5 -> bind.sin == -1 && Math.abs(bind.cos) < 0.00001f;
                case 2, 7 -> bind.sin == 1 && Math.abs(bind.cos) < 0.00001f;
                default -> bind.cos == -1 && Math.abs(bind.sin) < 0.00001f;
            };
            return aligned && LivingProps.ENABLED && light.shouldShowOnOverlay() ? tile + 9 : 0;
        }
        String model = "vp-extra/" + sprite.name + "/switch.obj";
        if ((tile != 0 && tile != 1 && tile != 4 && tile != 5)
                || !sprite.getProperties().has(IsoFlagType.HasLightOnSprite)
                || bind.x != 0 || bind.y != 0 || bind.z != 0 || bind.cos != 1 || bind.sin != 0
                || !path.equals(model) && !path.endsWith("/" + model)) {
            return 0;
        }
        // This includes seen, power and the room-switch inversion. Never create an animated attachment.
        return light.shouldShowOnOverlay()
                        && IsoSpriteManager.instance.namedMap.get("lighting_indoor_01_on_" + tile) != null
                ? tile + 1 : 0;
    }

    // VP model coordinates after OBJ import. Limit depth to the lower faceplate, excluding the toggle and back.
    static final String GLOW = """
        bool oldPointSwitchPixel(int indicator, vec3 local) {
          if (indicator>=9 && indicator<=16) {
            // Undo the pack's quarter turn. The instance root already includes the binding offset.
            int tile=indicator-9;
            float along=local.x;
            float depth=local.z;
            if (tile==1 || tile==5) {
              along=-local.z;
              depth=local.x;
            } else if (tile==2 || tile==7) {
              along=local.z;
              depth=-local.x;
            } else if (tile==3 || tile==6) {
              along=-local.x;
              depth=-local.z;
            }
            float center=tile<4 ? -0.265 : 0.3587;
            return abs(along-center)<=0.0225 && abs(local.y-1.327)<=0.0305
                && abs(depth-0.4593)<=0.0004;
          }
          if (indicator!=1 && indicator!=2 && indicator!=5 && indicator!=6) return false;
          bool north=indicator==1 || indicator==5;
          float along=north ? local.x : local.z;
          float depth=north ? local.z : local.x;
          float center=indicator<5 ? -0.32031 : 0.30469;
          float height=north ? 1.38526 : 1.37250;
          float front=north ? 0.42450 : 0.45575;
          return abs(along-center)<=0.019 && abs(local.y-height)<=0.023
              && depth>=front-0.0035 && depth<=front+0.0015;
        }
        """;
}
