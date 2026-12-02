.class public final Lorg/openfyt/canbus/RawCanHook;
.super Ljava/lang/Object;
.source "RawCanHook.smali"

# can2din: запис сирих кадрів Canbox у logcat (тег OpenFytCan).
#
# onFrame(data, start, length) викликається перед DataCanbus.sCanbus.onHandle(data, start, length)
# у парсері кадрів (CanbusTypeXP1 для Raise). Там start вказує на байт cmdType після 0x2E,
# а length не включає контрольну суму, тому хук друкує data[start-1 .. start+length] включно:
# "RX 2E <cmd> <len> <дані> <checksum>" — так само, як заводський оверлей CAN Log.
# Межі обрізаються до розміру масиву; будь-який виняток поглинається, щоб не зламати com.syu.ms.


.method private constructor <init>()V
    .locals 0

    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    return-void
.end method

.method public static onFrame([BII)V
    .locals 7

    :try_start_0
    if-eqz p0, :done

    array-length v0, p0

    # v1 = from = start - 1 (байт 0x2E), але не менше start
    add-int/lit8 v1, p1, -0x1

    if-gez v1, :from_ok

    move v1, p1

    :from_ok
    if-ltz v1, :done

    # v2 = to (не включно) = start + length + 1 (з контрольною сумою), не більше розміру масиву
    add-int v2, p1, p2

    add-int/lit8 v2, v2, 0x1

    if-le v2, v0, :to_ok

    move v2, v0

    :to_ok
    if-ge v1, v2, :done

    new-instance v3, Ljava/lang/StringBuilder;

    const-string v4, "RX"

    invoke-direct {v3, v4}, Ljava/lang/StringBuilder;-><init>(Ljava/lang/String;)V

    const-string v5, "0123456789ABCDEF"

    :loop
    if-ge v1, v2, :loop_end

    const/16 v4, 0x20

    invoke-virtual {v3, v4}, Ljava/lang/StringBuilder;->append(C)Ljava/lang/StringBuilder;

    aget-byte v4, p0, v1

    and-int/lit16 v4, v4, 0xff

    shr-int/lit8 v6, v4, 0x4

    invoke-virtual {v5, v6}, Ljava/lang/String;->charAt(I)C

    move-result v6

    invoke-virtual {v3, v6}, Ljava/lang/StringBuilder;->append(C)Ljava/lang/StringBuilder;

    and-int/lit8 v6, v4, 0xf

    invoke-virtual {v5, v6}, Ljava/lang/String;->charAt(I)C

    move-result v6

    invoke-virtual {v3, v6}, Ljava/lang/StringBuilder;->append(C)Ljava/lang/StringBuilder;

    add-int/lit8 v1, v1, 0x1

    goto :loop

    :loop_end
    const-string v4, "OpenFytCan"

    invoke-virtual {v3}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v3

    invoke-static {v4, v3}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I
    :try_end_0
    .catch Ljava/lang/Throwable; {:try_start_0 .. :try_end_0} :catch_0

    :done
    return-void

    :catch_0
    move-exception v0

    return-void
.end method
