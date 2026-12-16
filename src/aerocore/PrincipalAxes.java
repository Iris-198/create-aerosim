// SPDX-License-Identifier: MPL-2.0

package aerocore;

/** 用对称协方差矩阵求几何主轴，退化时采用确定性坐标轴，不读取玩家机头。 */
public final class PrincipalAxes {
    private PrincipalAxes(){}
    public static double[][] of(double[][] points) {
        double[] mean=new double[3];
        if(points.length==0)return new double[][]{{1,0,0},{0,1,0},{0,0,1}};
        for(var p:points)for(int i=0;i<3;i++)mean[i]+=p[i]/points.length;
        double[][] a=new double[3][3],v={{1,0,0},{0,1,0},{0,0,1}};
        for(var p:points)for(int i=0;i<3;i++)for(int j=0;j<3;j++)a[i][j]+=(p[i]-mean[i])*(p[j]-mean[j]);
        for(int k=0;k<32;k++) {
            int p=0,q=1;for(int i=0;i<3;i++)for(int j=i+1;j<3;j++)if(Math.abs(a[i][j])>Math.abs(a[p][q])){p=i;q=j;}
            if(Math.abs(a[p][q])<1e-12)break;
            double angle=.5*Math.atan2(2*a[p][q],a[q][q]-a[p][p]),c=Math.cos(angle),s=Math.sin(angle);
            double ap=a[p][p],aq=a[q][q],x=a[p][q];
            a[p][p]=c*c*ap-2*s*c*x+s*s*aq;a[q][q]=s*s*ap+2*s*c*x+c*c*aq;a[p][q]=a[q][p]=0;
            for(int i=0;i<3;i++) {
                if(i!=p&&i!=q){double ip=a[i][p],iq=a[i][q];a[i][p]=a[p][i]=c*ip-s*iq;a[i][q]=a[q][i]=s*ip+c*iq;}
                double ip=v[i][p],iq=v[i][q];v[i][p]=c*ip-s*iq;v[i][q]=s*ip+c*iq;
            }
        }
        Integer[] order={0,1,2};java.util.Arrays.sort(order,(i,j)->Double.compare(a[j][j],a[i][i]));
        double[][] result=new double[3][3];
        for(int k=0;k<3;k++) {
            int dominant=0;for(int i=0;i<3;i++){result[k][i]=v[i][order[k]];if(Math.abs(result[k][i])>Math.abs(result[k][dominant]))dominant=i;}
            if(result[k][dominant]<0)for(int i=0;i<3;i++)result[k][i]=-result[k][i];
        }
        return result;
    }
}
