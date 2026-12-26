package com.modulyard.assets.internal;

import com.modulyard.assets.Assets;
import com.modulyard.platform.BoughtFor;
import org.springframework.stereotype.Component;

/** Parts and work bought for a machine, a car or a building. */
@Component
class AssetBuying implements BoughtFor {

    @Override public Kind kind() { return Kind.ASSET; }
    @Override public String type() { return Assets.ASSET; }
    @Override public String title() { return "Asset"; }
}
