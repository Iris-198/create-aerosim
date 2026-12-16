// SPDX-License-Identifier: MPL-2.0

package aerocore.mod;

import aerocore.skin.BlockVolume.Box;
import aerocore.skin.HullSolid;
import aerocore.skin.HullSolid.Point;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/** Canonical FramedBlocks outlines expressed as solids, rotated by the block state. */
final class FramedGeometry {
    private FramedGeometry(){}

    static List<HullSolid> resolve(String path,BlockState state){
        if(path.equals("framed_cube"))return List.of(HullSolid.box(new Box(0,0,0,1,1,1)));
        if(path.equals("framed_slab")){
            String type=key(state,"type");
            return List.of(HullSolid.box(type.equals("double")?new Box(0,0,0,1,1,1):
                    type.equals("top")?new Box(0,.5,0,1,1,1):new Box(0,0,0,1,.5,1)));
        }
        if(path.equals("framed_prism"))return List.of(prism(state));
        if(path.equals("framed_sloped_prism"))return List.of(slopedPrism(state));
        if(path.equals("framed_pyramid"))return pyramid(state);
        if(!switch(path){
            case "framed_slope","framed_half_slope","framed_vertical_half_slope","framed_slope_slab",
                    "framed_slope_panel","framed_corner_slope","framed_inner_corner_slope" -> true;
            default -> false;
        })return null;
        int facing=facing(state);
        var local=switch(path){
            case "framed_slope" -> switch(key(state,"type")){
                case "bottom" -> List.of(ramp(1,1,1));
                case "top" -> List.of(ramp(1,1,1).transform(p->roll(p,2)));
                case "horizontal" -> List.of(vertical(1));
                default -> throw new IllegalArgumentException("unknown framed slope type");
            };
            case "framed_half_slope" -> {
                boolean right=flag(state,"right");
                var ramp=ramp(.5,1,1);
                yield List.of(flag(state,"top")
                        ?ramp.transform(p->new Point((right?.5:1)-p.x(),1-p.y(),p.z()))
                        :ramp.translate(right?0:.5,0,0));
            }
            case "framed_vertical_half_slope" -> List.of(vertical(.5).translate(0,flag(state,"top")?.5:0,0));
            case "framed_slope_slab" -> {
                boolean top=flag(state,"top"),upper=flag(state,"top_half");
                var ramp=ramp(1,.5,1);
                if(top)ramp=ramp.transform(p->new Point(1-p.x(),.5-p.y(),p.z()));
                yield List.of(ramp.translate(0,upper?.5:0,0));
            }
            case "framed_slope_panel" -> {
                int rotation=switch(key(state,"rotation")){
                    case "up" -> 0;
                    case "down" -> 2;
                    case "right" -> 1;
                    case "left" -> 3;
                    default -> throw new IllegalArgumentException("unknown framed panel rotation");
                };
                var ramp=ramp(1,1,.5).translate(0,0,flag(state,"front")?0:.5);
                yield List.of(ramp.transform(p->roll(p,rotation)));
            }
            case "framed_corner_slope","framed_inner_corner_slope" -> corner(state,path.contains("inner"));
            default -> throw new IllegalArgumentException(path);
        };
        return local.stream().map(s->s.transform(p->yaw(p,facing))).toList();
    }

    private static List<HullSolid> corner(BlockState state,boolean inner){
        String type=key(state,"type");
        boolean horizontal=type.startsWith("horizontal"),top=type.contains("top"),right=type.endsWith("right");
        List<HullSolid> pieces;
        if(inner){
            var ramp=ramp(1,1,1);
            pieces=horizontal?List.of(ramp,vertical(1).transform(p->new Point(1-p.x(),p.y(),p.z())))
                    :List.of(ramp,ramp.transform(p->new Point(p.z(),p.y(),p.x())));
        }else{
            var a=new Point(0,0,0);var b=new Point(1,0,0);
            var c=new Point(1,0,1);var d=new Point(0,0,1);var e=new Point(1,1,1);
            var base=List.of(a,b,c,d);
            var pyramid=HullSolid.pyramid(base,e);
            pieces=List.of(horizontal?pyramid.transform(p->new Point(1-p.x(),1-p.z(),1-p.y())):pyramid);
        }
        if(!horizontal)return top?pieces.stream().map(s->s.transform(p->roll(yaw(p,1),2))).toList():pieces;
        int rotation=right?(top?3:0):(top?2:1);
        return pieces.stream().map(s->s.transform(p->roll(p,rotation))).toList();
    }

    private static HullSolid prism(BlockState state){
        String orientation=key(state,"facing_axis");
        String[] pair=orientation.split("_");
        if(pair.length!=2)throw new IllegalArgumentException("unknown framed prism axis");
        Direction facing=Direction.valueOf(pair[0].toUpperCase(Locale.ROOT));
        boolean x=pair[1].equals("x"),y=pair[1].equals("y");
        var prism=HullSolid.prism(List.of(new Point(0,0,0),new Point(1,0,0),new Point(.5,.5,0)),new Point(0,0,1));
        if(facing.getAxis()==Direction.Axis.Y)
            return prism.transform(p->facing==Direction.DOWN?roll(yaw(p,x?3:0),2):yaw(p,x?3:0));
        return prism.transform(p->{
            Point turned=new Point(p.x(),1-p.z(),p.y());
            return yaw(roll(turned,y?0:1),facing.get2DDataValue());
        });
    }

    private static HullSolid slopedPrism(BlockState state){
        var pair=key(state,"facing_dir").split("_");
        if(pair.length!=2)throw new IllegalArgumentException("unknown framed prism orientation");
        var face=Direction.valueOf(pair[0].toUpperCase(Locale.ROOT));
        var along=Direction.valueOf(pair[1].toUpperCase(Locale.ROOT));
        var base=List.of(new Point(0,0,0),new Point(1,0,0),new Point(1,0,1),new Point(0,0,1));
        var prism=HullSolid.roof(base,new Point(.5,.5,.5),new Point(.5,.5,1));
        if(face.getAxis()==Direction.Axis.Y)return prism.transform(p->yaw(face==Direction.DOWN?roll(p,2):p,along.get2DDataValue()));
        int bank=along==Direction.DOWN?0:along==face.getCounterClockWise()?1:along==face.getClockWise()?3:2;
        return prism.transform(p->yaw(roll(new Point(p.x(),1-p.z(),p.y()),bank),face.get2DDataValue()));
    }

    private static List<HullSolid> pyramid(BlockState state){
        var direction=Direction.valueOf(key(state,"facing").toUpperCase(Locale.ROOT));
        var base=List.of(new Point(0,0,0),new Point(1,0,0),new Point(1,0,1),new Point(0,0,1));
        String connection=state.getBlock().getStateDefinition().getProperty("pillar")==null?"none":key(state,"pillar");
        var solids=switch(connection){
            case "none" -> List.of(HullSolid.pyramid(base,new Point(.5,1,.5)));
            case "pillar","post" -> {
                double inset=connection.equals("pillar")?.25:.375;
                double y=inset*2;
                yield List.of(HullSolid.pyramid(base,new Point(.5,1,.5)).truncate(1,y),
                        HullSolid.box(new Box(inset,y,inset,1-inset,1,1-inset)));
            }
            default -> throw new IllegalArgumentException("unknown framed pillar connection");
        };
        return solids.stream().map(s->s.transform(p->switch(direction){
            case UP -> p;
            case DOWN -> roll(p,2);
            default -> roll(pitch(p,1-direction.get2DDataValue()),1);
        })).toList();
    }

    private static Point pitch(Point p,int steps){
        return switch(steps&3){
            case 1 -> new Point(p.x(),1-p.z(),p.y());
            case 2 -> new Point(p.x(),1-p.y(),1-p.z());
            case 3 -> new Point(p.x(),p.z(),1-p.y());
            default -> p;
        };
    }

    private static HullSolid ramp(double width,double height,double run){
        return HullSolid.prism(List.of(new Point(0,0,0),new Point(0,0,run),new Point(0,height,run)),new Point(width,0,0));
    }

    private static HullSolid vertical(double height){
        return HullSolid.prism(List.of(new Point(1,0,0),new Point(1,0,1),new Point(0,0,1)),new Point(0,height,0));
    }

    private static int facing(BlockState state){
        var property=state.getBlock().getStateDefinition().getProperty("facing");
        if(property!=null&&state.getValue(property) instanceof Direction direction&&direction.getAxis().isHorizontal())
            return direction.get2DDataValue();
        throw new IllegalArgumentException("unknown framed orientation");
    }

    private static String key(BlockState state,String name){
        var property=state.getBlock().getStateDefinition().getProperty(name);
        if(property==null)throw new IllegalArgumentException("missing framed property "+name);
        var value=state.getValue(property);
        return value instanceof net.minecraft.util.StringRepresentable serial?serial.getSerializedName():value.toString().toLowerCase(Locale.ROOT);
    }

    private static boolean flag(BlockState state,String name){return key(state,name).equals("true");}

    private static Point yaw(Point p,int steps){
        return switch(steps&3){
            case 1 -> new Point(1-p.z(),p.y(),p.x());
            case 2 -> new Point(1-p.x(),p.y(),1-p.z());
            case 3 -> new Point(p.z(),p.y(),1-p.x());
            default -> p;
        };
    }

    private static Point roll(Point p,int steps){
        return switch(steps&3){
            case 1 -> new Point(1-p.y(),p.x(),p.z());
            case 2 -> new Point(1-p.x(),1-p.y(),p.z());
            case 3 -> new Point(p.y(),1-p.x(),p.z());
            default -> p;
        };
    }
}
