const assert = require('node:assert/strict');

// Test the union consumed by the entry form, dictionary view and vision prompt.
// An exclusion must hold even if a second profile supplies the same code.
module.exports = function checkScopes(scopes, categories) {
  function check(types, required, excluded = {}) {
    for (const type of types.split(' ')) {
      const options = scopes.get(type);
      assert(options, 'Missing type ' + type);
      for (const [rules, expected] of [[required,true], [excluded,false]]) {
        for (const [dim, terms] of Object.entries(rules)) {
          for (const term of terms.split('、')) {
            const key = categories.get(type) + '-' + dim + '-' + term;
            assert.equal(options.has(key), expected, type + (expected ? ' needs ' : ' excludes ') + key);
          }
        }
      }
    }
  }
  check('STRAIGHT_SOFA', {
    A:'一字型', B:'中高靠背、翼形包裹靠背', C:'标准方扶手、宽厚扶手、无扶手、卷边外翻扶手',
    D:'细金属腿、实木腿、落地底座、金属框架底座、敦实柱腿', F:'光面软包、饱满蓬松软包、绗缝、拉扣、分块面包块'
  }, {A:'L形、端头长躺位', B:'双向靠背', C:'开放式贵妃端、斜接楔形角件'});
  check('SINGLE_SOFA SECTIONAL_SOFA MODULAR_SOFA LOUNGE_BOOTH',{B:'中高靠背',C:'无扶手'});
  check('LOUNGE_CHAIR',{C:'标准方扶手',D:'细金属腿',F:'头枕调节、椅背升降、升降'});
  check('ARMCHAIR',{C:'固定扶手'},{C:'无扶手'});
  check('FLOOR_CHAIR',{A:'贴地折背形'},{B:'无靠背'});
  check('STOOL OTTOMAN POUF',{B:'无靠背'},{B:'低靠背、编织镂空靠背'});
  check('HANGING_CHAIR',{D:'双点悬挂、独立吊椅架'},{D:'落地底座',F:'移动'});
  check('BAR_CHAIR BAR_STOOL',{B:'镂空网格靠背',D:'四脚底座、四直腿'});
  check('BAR_CHAIR',{}, {B:'无靠背'});
  check('BACKLESS_STOOL',{B:'无靠背'},{B:'高靠背、低靠背、镂空网格靠背'});
  check('FIXED_SCREEN',{D:'墙面固定'},{A:'折叠串片',D:'脚轮移动、脚轮并排底脚、地轨滑动',F:'可移动、可折叠、滑移'});
  check('MOBILE_SCREEN',{D:'脚轮移动',F:'可移动'},{D:'墙面固定、顶天立地'});
  check('SLIDING_PARTITION',{F:'滑移',D:'地轨滑动'},{D:'脚轮移动、配重盘'});
  check('HANGING_DIVIDER',{D:'吊顶悬挂'},{D:'脚轮移动、墙面固定、地轨滑动'});
  check('MOBILE_CART',{B:'抽屉为主',D:'四脚轮',F:'抽屉、移动'},{A:'墙挂箱体',D:'墙面固定、固定立柱、箱式落地'});
  check('MOBILE_PEDESTAL',{D:'可锁脚轮'},{D:'固定底脚、悬挂底梁'});
  check('DISPLAY_CABINET',{A:'矮柜、低长柜',B:'玻璃门'});
  check('KITCHEN_WALL_UNIT',{D:'墙面挂轨'},{D:'带轮、箱式落地',F:'移动'});
  check('COFFEE_TABLE SIDE_TABLE',{A:'鹅卵石形',B:'可升起桌面',F:'升降台面'});
  check('CONFERENCE_TABLE HUDDLE_TABLE',{A:'弧形'});
  check('HEIGHT_ADJUSTABLE_DESK',{D:'四直腿、联动多柱'});
  check('GUEST_CHAIR MEETING_CHAIR',{D:'三脚',C:'翻转写字板',F:'储物'});
  check('GUEST_CHAIR MEETING_CHAIR TRAINING_CHAIR',{C:'摆入式写字板、翻转写字板',F:'座下储物'});
  check('TASK_CHAIR EXECUTIVE_CHAIR LOUNGE_CHAIR',{F:'腰靠随动、后仰悬停'});
  check('WRITING_DESK COMPUTER_DESK',{F:'插座、USB接口、无线充电'},{F:'插座/USB/无线充电'});
  check('FOLDING_SCREEN',{C:'片间铰链',F:'吸声'},{C:'合页铰接',F:'声学吸音'});
  check('SPRING_MATTRESS',{A:'矩形'});
  check('DRAPE_CURTAIN',{F:'手拉'},{D:'手拉'});
  check('CURVED_SOFA',{A:'弧形、环抱形'},{A:'弧形/环抱形'});
  check('GUEST_CHAIR MEETING_CHAIR',{}, {A:'长条排座'});
  check('BEAM_SEATING',{A:'长条排座'});
  check('ROUND_DINING_TABLE',{A:'圆桌'},{A:'矩形'});
  check('MURPHY_BED',{A:'横向翻床、纵向翻床',F:'翻墙收纳'});
  check('CLAMP_LIGHT',{D:'桌边夹'},{D:'落地立式'});
  check('WALL_DESK',{D:'墙铰链'},{D:'四直腿'});
  check('SPRING_MATTRESS',{}, {F:'充气'});
  check('WALL_MIRROR',{D:'壁挂'},{D:'台面摆放'});
  check('ROUND_RUG',{A:'圆形'},{A:'矩形'});
  check('CURTAIN_TRACK',{D:'顶装轨道'},{A:'重叠面板组',F:'全遮光'});
  check('ROLLER_BLIND',{D:'卷帘槽盒'},{A:'百叶帘'});
};
