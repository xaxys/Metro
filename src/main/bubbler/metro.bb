// Metro v2.0 Bubbler record schema.
//   schemaVersion 1 (legacy read-only): raw Bb* entity struct.
//   schemaVersion 2 (TLV framed): BbRecordHeader | base Bb* body | ext_count * (BbExtHeader | payload).
//
// Assigned TLV extension IDs for ENTITY_LINE (base BbLine remains unchanged for compatibility):
//   ext_id = 1 : managers      - packed 16-byte big-endian (msb, lsb) UUID sequence (omitted when empty)
//   ext_id = 2 : fare_override - plain UTF-8 BigDecimal string (omitted when null)
//   ext_id = 3 : public_line   - legacy v2.0.0-2.0.2 read-only flag (no longer emitted; creatorUuid == null means server/public)
//
// Regenerate Java sources with Bubbler v3.2.0+:
//   bubbler -t java -memcpy -o src/main/java src/main/bubbler/metro.bb

package metro;

option java_package = "com.github.xaxys.metro.storage.codec.bubbler";

// Fixed-size 12-byte (96-bit) framing header preceding every schemaVersion 2 Bubbler record.
struct BbRecordHeader {
    uint8 magic;
    uint8 entity_type;
    uint8 base_version;
    uint8 flags;
    uint32 base_len;
    uint16 ext_count;
    uint16 reserved;
};

// Fixed-size 6-byte (48-bit) TLV extension chunk header followed by ext_len payload bytes.
struct BbExtHeader {
    uint16 ext_id;
    uint32 ext_len;
};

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
