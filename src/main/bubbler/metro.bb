// Metro v2.0 Bubbler record schema (schema version 1).
// Regenerate Java sources with Bubbler v3.2.0+:
//   bubbler -t java -memcpy -o src/main/java src/main/bubbler/metro.bb

package metro;

option java_package = "com.github.xaxys.metro.storage.codec.bubbler";

struct BbLine {
    int64 id_msb;
    int64 id_lsb;
    string name;
    uint8 mode;
    float64 speed;
    bool has_creator;
    int64 creator_msb;
    int64 creator_lsb;
};

struct BbStation {
    int64 id_msb;
    int64 id_lsb;
    int64 line_id_msb;
    int64 line_id_lsb;
    int32 station_index;
    string name;
};

struct BbPlatform {
    int64 id_msb;
    int64 id_lsb;
    int64 station_id_msb;
    int64 station_id_lsb;
    int32 tag_number;
    int64 world_id_msb;
    int64 world_id_lsb;
    int32 pos_x;
    int32 pos_y;
    int32 pos_z;
    string sign_facing;
    string launch_direction;
    uint8 bound;
    bool has_selected_dest;
    int64 selected_dest_msb;
    int64 selected_dest_lsb;
};

struct BbRouter {
    int64 id_msb;
    int64 id_lsb;
    int64 line_id_msb;
    int64 line_id_lsb;
    int32 tag_number;
    int64 world_id_msb;
    int64 world_id_lsb;
    int32 pos_x;
    int32 pos_y;
    int32 pos_z;
    string facing;
    string rule_1;
    string rule_2;
};

struct BbOpenDoor {
    int64 world_id_msb;
    int64 world_id_lsb;
    int32 pos_x;
    int32 pos_y;
    int32 pos_z;
    string block_data;
    int64 opened_at;
};

struct BbMeta {
    string meta_value;
};
