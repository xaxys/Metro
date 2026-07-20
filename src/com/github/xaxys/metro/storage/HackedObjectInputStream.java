package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.data.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;

class HackedObjectInputStream extends ObjectInputStream {

    public HackedObjectInputStream(InputStream in) throws IOException {
        super(in);
    }

    @Override
    protected ObjectStreamClass readClassDescriptor() throws IOException, ClassNotFoundException {
        ObjectStreamClass resultClassDescriptor = super.readClassDescriptor();

        if (resultClassDescriptor.getName().equals("com.github.xaxys.metro.DataBase"))
            resultClassDescriptor = ObjectStreamClass.lookup(DataBaseV1.class);

        if (resultClassDescriptor.getName().equals("com.github.xaxys.metro.MetroLine"))
            resultClassDescriptor = ObjectStreamClass.lookup(MetroLineV1.class);

        if (resultClassDescriptor.getName().equals("com.github.xaxys.metro.MetroStation"))
            resultClassDescriptor = ObjectStreamClass.lookup(MetroStationV1.class);

        if (resultClassDescriptor.getName().equals("com.github.xaxys.metro.Route"))
            resultClassDescriptor = ObjectStreamClass.lookup(Route.class);

        if (resultClassDescriptor.getName().equals("com.github.xaxys.metro.Position"))
            resultClassDescriptor = ObjectStreamClass.lookup(Position.class);

        if (resultClassDescriptor.getName().equals("com.github.xaxys.metro.MetroStation$Direction"))
            resultClassDescriptor = ObjectStreamClass.lookup(MetroStationV1.Direction.class);

        return resultClassDescriptor;
    }
}